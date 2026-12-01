package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota;

import co.edu.udistrital.accionesud.mercado.domain.model.EstadisticasCuota;
import co.edu.udistrital.accionesud.mercado.domain.model.TokenBucket;
import co.edu.udistrital.accionesud.mercado.domain.port.out.LimitadorCuotaPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RegistroConsumoCuotaPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Limitador de cuota de un proveedor de datos basado en Token Bucket (SCRUM-24).
 *
 * <p>Se crea una instancia por proveedor (Alpaca, Alpha Vantage, Finnhub, Polygon). Cada
 * proveedor declara uno o varios límites de su plan (p. ej. 200/min en Alpaca; 5/min y
 * 25/día en Alpha Vantage). El tope de diseño de cada límite es {@code porcentajeTope}%
 * (60 % por defecto).</p>
 *
 * <ul>
 *   <li><b>Token Bucket</b> por límite: capacidad = tope, recarga = tope por periodo.</li>
 *   <li><b>Ventana móvil</b> por límite: cuenta las llamadas reales y garantiza que en
 *   ningún periodo se supere el tope (el balde por sí solo permitiría hasta 2×).</li>
 *   <li><b>Alarma</b>: si un intento superaría algún tope, se rechaza y se registra un log
 *   {@code ERROR} con el marcador {@code ALARMA_CUOTA_<PROVEEDOR>}.</li>
 *   <li><b>Persistencia</b>: los límites marcados como persistentes (p. ej. la cuota mensual
 *   de Marketstack) guardan cada llamada en un {@link RegistroConsumoCuotaPort} y, al crear
 *   el limitador, recuperan las llamadas de la ventana vigente. Así un reinicio de la
 *   aplicación no restablece la cuota del periodo de facturación.</li>
 * </ul>
 */
public class LimitadorCuotaTokenBucketAdapter implements LimitadorCuotaPort {

    public static final String PREFIJO_ALARMA = "ALARMA_CUOTA_";

    private static final Logger log = LoggerFactory.getLogger(LimitadorCuotaTokenBucketAdapter.class);
    /** Evita inundar el log: como máximo una alarma cada 10 s. */
    private static final Duration ESPACIO_ENTRE_ALARMAS = Duration.ofSeconds(10);

    /**
     * Límite del plan de un proveedor: {@code llamadas} por {@code periodo}. Si es
     * {@code persistente}, el conteo de su ventana se conserva entre reinicios.
     */
    public record Limite(long llamadas, Duration periodo, boolean persistente) {
        public Limite {
            if (llamadas <= 0 || periodo == null || periodo.isZero() || periodo.isNegative()) {
                throw new IllegalArgumentException("Límite de cuota inválido: " + llamadas + "/" + periodo);
            }
        }

        public Limite(long llamadas, Duration periodo) {
            this(llamadas, periodo, false);
        }

        public static Limite porMinuto(long llamadas) {
            return new Limite(llamadas, Duration.ofMinutes(1));
        }

        public static Limite porDia(long llamadas) {
            return new Limite(llamadas, Duration.ofDays(1));
        }

        /**
         * Cuota mensual, persistente entre reinicios (p. ej. Marketstack). La ventana móvil es de
         * 31 días para que ningún mes calendario (≤ 31 días) pueda acumular más del tope.
         */
        public static Limite porMes(long llamadas) {
            return new Limite(llamadas, Duration.ofDays(31), true);
        }
    }

    private final String proveedor;
    private final String marcadorAlarma;
    private final RelojPort reloj;
    private final RegistroConsumoCuotaPort registro;
    private final List<Ventana> ventanas = new ArrayList<>();

    private long llamadasTotales;
    private long llamadasRechazadas;
    private long alarmasEmitidas;
    private Instant ultimaAlarma;

    public LimitadorCuotaTokenBucketAdapter(String proveedor, List<Limite> limites, int porcentajeTope,
                                            RelojPort reloj) {
        this(proveedor, limites, porcentajeTope, reloj, null);
    }

    /**
     * @param registro almacén del consumo de los límites persistentes; si es {@code null}, todos
     *                 los límites se llevan solo en memoria.
     */
    public LimitadorCuotaTokenBucketAdapter(String proveedor, List<Limite> limites, int porcentajeTope,
                                            RelojPort reloj, RegistroConsumoCuotaPort registro) {
        if (porcentajeTope <= 0 || porcentajeTope > 100) {
            throw new IllegalArgumentException("El porcentaje del tope debe estar entre 1 y 100");
        }
        if (limites == null || limites.isEmpty()) {
            throw new IllegalArgumentException("Debe existir al menos un límite de cuota");
        }
        this.proveedor = proveedor;
        this.marcadorAlarma = PREFIJO_ALARMA + proveedor.toUpperCase(Locale.ROOT);
        this.reloj = reloj;
        this.registro = registro;
        Instant inicio = reloj.ahora();
        for (Limite limite : limites) {
            long tope = Math.max(1, (limite.llamadas() * porcentajeTope) / 100);
            Ventana ventana = new Ventana(limite, tope, new TokenBucket(tope, tope, limite.periodo(), inicio));
            if (esPersistente(limite)) {
                // Recupera las llamadas de la ventana vigente: el reinicio no devuelve cuota.
                List<Instant> previas = registro.llamadasDesde(proveedor, limite.periodo(),
                        inicio.minus(limite.periodo()));
                previas.forEach(ventana::recuperar);
                log.info("Limitador de cuota {}: {} llamadas ya consumidas en la ventana de {}",
                        proveedor, previas.size(), limite.periodo());
            }
            ventanas.add(ventana);
            log.info("Limitador de cuota {}: límite {} llamadas/{}, tope de diseño {}% = {}",
                    proveedor, limite.llamadas(), limite.periodo(), porcentajeTope, tope);
        }
    }

    private boolean esPersistente(Limite limite) {
        return limite.persistente() && registro != null;
    }

    @Override
    public synchronized boolean intentarConsumir() {
        Instant ahora = reloj.ahora();
        ventanas.forEach(v -> v.purgar(ahora));

        Ventana excedida = ventanas.stream().filter(v -> !v.tieneEspacio(ahora)).findFirst().orElse(null);
        if (excedida == null) {
            ventanas.forEach(v -> v.registrar(ahora));
            ventanas.stream()
                    .filter(v -> esPersistente(v.limite))
                    .forEach(v -> registro.registrar(proveedor, v.limite.periodo(), ahora));
            llamadasTotales++;
            return true;
        }
        llamadasRechazadas++;
        emitirAlarma(ahora, excedida);
        return false;
    }

    @Override
    public synchronized EstadisticasCuota estadisticas() {
        Instant ahora = reloj.ahora();
        ventanas.forEach(v -> v.purgar(ahora));
        Ventana principal = ventanas.get(0);
        return new EstadisticasCuota(proveedor, principal.limite.llamadas(), principal.tope,
                principal.llamadas.size(), llamadasTotales, llamadasRechazadas, alarmasEmitidas);
    }

    private void emitirAlarma(Instant ahora, Ventana ventana) {
        if (ultimaAlarma != null && Duration.between(ultimaAlarma, ahora).compareTo(ESPACIO_ENTRE_ALARMAS) < 0) {
            return;
        }
        ultimaAlarma = ahora;
        alarmasEmitidas++;
        ObservabilityEvents.quotaExhausted(proveedorNormalizado(), "market_data.request");
        log.error("{}: se intentó superar el tope de diseño ({} de {} llamadas por {}). "
                        + "Llamadas en la ventana: {}, rechazadas acumuladas: {}",
                marcadorAlarma, ventana.tope, ventana.limite.llamadas(), ventana.limite.periodo(),
                ventana.llamadas.size(), llamadasRechazadas);
    }

    private String proveedorNormalizado() {
        String valor = proveedor.toLowerCase(Locale.ROOT);
        if (valor.contains("alpaca")) return "alpaca";
        if (valor.contains("alpha")) return "alpha_vantage";
        if (valor.contains("finnhub")) return "finnhub";
        if (valor.contains("polygon")) return "polygon";
        return "unknown";
    }

    /** Estado de un límite: balde de fichas + registro de llamadas en la ventana móvil. */
    private static final class Ventana {
        private final Limite limite;
        private final long tope;
        private final TokenBucket balde;
        private final Deque<Instant> llamadas = new ArrayDeque<>();

        private Ventana(Limite limite, long tope, TokenBucket balde) {
            this.limite = limite;
            this.tope = tope;
            this.balde = balde;
        }

        void purgar(Instant ahora) {
            Instant desde = ahora.minus(limite.periodo());
            while (!llamadas.isEmpty() && !llamadas.peekFirst().isAfter(desde)) {
                llamadas.removeFirst();
            }
        }

        boolean tieneEspacio(Instant ahora) {
            return llamadas.size() < tope && balde.fichasDisponibles(ahora) >= 1;
        }

        void registrar(Instant ahora) {
            balde.intentarConsumir(ahora);
            llamadas.addLast(ahora);
        }

        /**
         * Reincorpora una llamada hecha antes del arranque. Cuenta en la ventana móvil (que es la
         * que garantiza el tope del periodo) y descuenta una ficha del balde.
         */
        void recuperar(Instant instante) {
            llamadas.addLast(instante);
            balde.intentarConsumir(instante);
        }
    }
}
