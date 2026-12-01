package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor;

import co.edu.udistrital.accionesud.mercado.domain.model.Accion;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.Cotizacion;
import co.edu.udistrital.accionesud.mercado.domain.model.Sector;
import co.edu.udistrital.accionesud.mercado.domain.port.out.AccionCatalogoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.LimitadorCuotaPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ProveedorDatosMercadoPort.EstadoReportado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.internacional.ProveedorInternacional;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import co.edu.udistrital.accionesud.mercado.support.RelojControlable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Failover del adaptador internacional cuando Marketstack solo cubre LSE: para TSE y ASX se debe
 * SALTAR a Marketstack SIN consumir su cuota mensual y resolver con el proveedor de respaldo.
 */
@DisplayName("AdaptadorInternacionalDatos - failover por cobertura de mercado")
class AdaptadorInternacionalDatosFailoverTest {

    /** Proveedor de prueba: declara qué mercados soporta y cuenta cuántas veces se le cotiza. */
    private static class ProveedorFake implements ProveedorInternacional {
        private final String nombre;
        private final Set<CodigoMercado> soportados;
        private final boolean devuelveDato;
        final AtomicInteger cotizaciones = new AtomicInteger();
        Duration intervaloReconsulta = Duration.ZERO;

        ProveedorFake(String nombre, Set<CodigoMercado> soportados, boolean devuelveDato) {
            this.nombre = nombre;
            this.soportados = soportados;
            this.devuelveDato = devuelveDato;
        }

        @Override public String nombre() { return nombre; }
        @Override public boolean estaDisponible() { return true; }
        @Override public boolean soporta(CodigoMercado codigo) { return soportados.contains(codigo); }
        @Override public Optional<EstadoReportado> consultar(CodigoMercado codigo) { return Optional.empty(); }
        @Override public Duration intervaloMinimoReconsulta() { return intervaloReconsulta; }

        @Override
        public Optional<Cotizacion> cotizar(String simbolo, String ticker, Instant recibidoEn) {
            cotizaciones.incrementAndGet();
            return devuelveDato
                    ? Optional.of(Cotizacion.de(ticker, new BigDecimal("10.00"), null, null, 1, recibidoEn, nombre))
                    : Optional.empty();
        }
    }

    /** Limitador que cuenta cuántas veces se intentó consumir cuota (siempre concede). */
    private static class LimitadorContador implements LimitadorCuotaPort {
        final AtomicInteger intentos = new AtomicInteger();
        @Override public boolean intentarConsumir() { intentos.incrementAndGet(); return true; }
        @Override public co.edu.udistrital.accionesud.mercado.domain.model.EstadisticasCuota estadisticas() {
            return null; // no se usa en este flujo de prueba
        }
    }

    private final RelojPort reloj = () -> Instant.parse("2026-11-30T12:00:00Z");

    private AccionCatalogoPort catalogoCon(String ticker, CodigoMercado mercado) {
        Accion accion = new Accion(ticker, ticker + " S.A.", mercado, Sector.TECNOLOGIA, "USD");
        return new AccionCatalogoPort() {
            @Override public List<Accion> listar() { return List.of(accion); }
            @Override public Optional<Accion> buscarPorTicker(String t) {
                return t.equalsIgnoreCase(ticker) ? Optional.of(accion) : Optional.empty();
            }
        };
    }

    @Test
    @DisplayName("para TSE se salta Marketstack sin gastar su cuota y lo resuelve el respaldo")
    void tseSaltaMarketstackSinGastarCuota() {
        ProveedorFake marketstack = new ProveedorFake("MARKETSTACK", Set.of(CodigoMercado.LSE), true);
        ProveedorFake respaldo = new ProveedorFake("ALPHA_VANTAGE",
                Set.of(CodigoMercado.LSE, CodigoMercado.TSE, CodigoMercado.ASX), true);
        LimitadorContador limMarketstack = new LimitadorContador();
        LimitadorContador limRespaldo = new LimitadorContador();

        AdaptadorInternacionalDatos adaptador = new AdaptadorInternacionalDatos(
                List.of(marketstack, respaldo),
                Map.of("MARKETSTACK", limMarketstack, "ALPHA_VANTAGE", limRespaldo),
                catalogoCon("7203", CodigoMercado.TSE),
                new MercadosProperties.Internacional(),
                reloj);

        List<Cotizacion> cotizaciones = adaptador.consultarCotizaciones(Set.of("7203"));

        assertThat(cotizaciones).hasSize(1);
        assertThat(cotizaciones.get(0).fuente()).isEqualTo("ALPHA_VANTAGE");
        // Marketstack NO se consultó ni consumió cuota (no cubre TSE); el respaldo sí.
        assertThat(marketstack.cotizaciones.get()).isZero();
        assertThat(limMarketstack.intentos.get()).isZero();
        assertThat(respaldo.cotizaciones.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("para LSE sí usa Marketstack (proveedor primario)")
    void lseUsaMarketstack() {
        ProveedorFake marketstack = new ProveedorFake("MARKETSTACK", Set.of(CodigoMercado.LSE), true);
        ProveedorFake respaldo = new ProveedorFake("ALPHA_VANTAGE",
                Set.of(CodigoMercado.LSE, CodigoMercado.TSE, CodigoMercado.ASX), true);
        LimitadorContador limMarketstack = new LimitadorContador();
        LimitadorContador limRespaldo = new LimitadorContador();

        AdaptadorInternacionalDatos adaptador = new AdaptadorInternacionalDatos(
                List.of(marketstack, respaldo),
                Map.of("MARKETSTACK", limMarketstack, "ALPHA_VANTAGE", limRespaldo),
                catalogoCon("SHEL", CodigoMercado.LSE),
                new MercadosProperties.Internacional(),
                reloj);

        List<Cotizacion> cotizaciones = adaptador.consultarCotizaciones(Set.of("SHEL"));

        assertThat(cotizaciones).hasSize(1);
        assertThat(cotizaciones.get(0).fuente()).isEqualTo("MARKETSTACK");
        assertThat(marketstack.cotizaciones.get()).isEqualTo(1);
        assertThat(respaldo.cotizaciones.get()).isZero();
    }

    @Test
    @DisplayName("un dato EOD de Marketstack no se vuelve a pedir antes del intervalo de reconsulta")
    void datoEodNoSeReconsultaAntesDelIntervalo() {
        ProveedorFake marketstack = new ProveedorFake("MARKETSTACK", Set.of(CodigoMercado.LSE), true);
        marketstack.intervaloReconsulta = Duration.ofHours(24);
        ProveedorFake respaldo = new ProveedorFake("ALPHA_VANTAGE",
                Set.of(CodigoMercado.LSE, CodigoMercado.TSE, CodigoMercado.ASX), true);
        LimitadorContador limMarketstack = new LimitadorContador();
        LimitadorContador limRespaldo = new LimitadorContador();
        RelojControlable relojControlable = new RelojControlable(Instant.parse("2026-11-30T09:00:00Z"));

        AdaptadorInternacionalDatos adaptador = new AdaptadorInternacionalDatos(
                List.of(marketstack, respaldo),
                Map.of("MARKETSTACK", limMarketstack, "ALPHA_VANTAGE", limRespaldo),
                catalogoCon("SHEL", CodigoMercado.LSE),
                new MercadosProperties.Internacional(),
                relojControlable);

        // Un ciclo por minuto durante una hora de mercado abierto.
        for (int ciclo = 0; ciclo < 60; ciclo++) {
            List<Cotizacion> cotizaciones = adaptador.consultarCotizaciones(Set.of("SHEL"));
            assertThat(cotizaciones).singleElement()
                    .satisfies(c -> assertThat(c.fuente()).isEqualTo("MARKETSTACK"));
            relojControlable.avanzar(Duration.ofMinutes(1));
        }
        assertThat(marketstack.cotizaciones.get()).as("una sola llamada real").isEqualTo(1);
        assertThat(limMarketstack.intentos.get()).as("una sola ficha de cuota").isEqualTo(1);
        assertThat(respaldo.cotizaciones.get()).as("no se gasta la cuota del respaldo").isZero();
        assertThat(limRespaldo.intentos.get()).isZero();

        // Vencido el intervalo, se vuelve a pedir el cierre nuevo.
        relojControlable.avanzar(Duration.ofHours(24));
        adaptador.consultarCotizaciones(Set.of("SHEL"));
        assertThat(marketstack.cotizaciones.get()).isEqualTo(2);
        assertThat(limMarketstack.intentos.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("los proveedores sin intervalo de reconsulta se piden en cada ciclo")
    void sinIntervaloSeConsultaEnCadaCiclo() {
        ProveedorFake respaldo = new ProveedorFake("ALPHA_VANTAGE",
                Set.of(CodigoMercado.LSE, CodigoMercado.TSE, CodigoMercado.ASX), true);
        AdaptadorInternacionalDatos adaptador = new AdaptadorInternacionalDatos(
                List.of(respaldo), Map.of(), catalogoCon("7203", CodigoMercado.TSE),
                new MercadosProperties.Internacional(), reloj);

        adaptador.consultarCotizaciones(Set.of("7203"));
        adaptador.consultarCotizaciones(Set.of("7203"));

        assertThat(respaldo.cotizaciones.get()).isEqualTo(2);
    }
}
