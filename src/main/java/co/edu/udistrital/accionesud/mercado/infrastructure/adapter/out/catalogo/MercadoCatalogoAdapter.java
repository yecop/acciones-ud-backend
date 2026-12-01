package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.catalogo;

import co.edu.udistrital.accionesud.mercado.domain.exception.MercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.model.CalendarioFeriados;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.HorarioOperacion;
import co.edu.udistrital.accionesud.mercado.domain.model.Mercado;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercadoListado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ConfiguracionMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.MercadoCatalogoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RestriccionesMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Catálogo de mercados para pruebas y entornos sin base de datos (perfil {@code test}).
 *
 * <p>Mantiene la configuración original escrita en código y los feriados de
 * {@link MercadosProperties}, pero permite modificarlos en memoria para que los tests de las
 * operaciones administrativas vean el cambio en consultas posteriores. En perfiles con BD se usa
 * {@link MercadoCatalogoJdbcAdapter}.</p>
 */
@Component
@Profile("test")
public class MercadoCatalogoAdapter implements MercadoCatalogoPort, ConfiguracionMercadoRepositoryPort,
        RestriccionesMercadoRepositoryPort {

    private final Map<CodigoMercado, Configuracion> mercados = new EnumMap<>(CodigoMercado.class);

    public MercadoCatalogoAdapter(MercadosProperties properties) {
        registrar(CodigoMercado.NYSE, "New York Stock Exchange", "America/New_York", 9, 30, 16, 0);
        registrar(CodigoMercado.NASDAQ, "NASDAQ", "America/New_York", 9, 30, 16, 0);
        registrar(CodigoMercado.LSE, "London Stock Exchange", "Europe/London", 8, 0, 16, 30);
        registrar(CodigoMercado.TSE, "Tokyo Stock Exchange", "Asia/Tokyo", 9, 0, 15, 0);
        registrar(CodigoMercado.ASX, "Australian Securities Exchange", "Australia/Sydney", 10, 0, 16, 0);

        if (properties != null && properties.getFeriados() != null) {
            for (MercadosProperties.Feriado feriado : properties.getFeriados()) {
                Configuracion configuracion = mercados.get(CodigoMercado.desde(feriado.getMercado()));
                if (configuracion != null) {
                    configuracion.feriados.put(LocalDate.parse(feriado.getFecha()),
                            feriado.getDescripcion() != null ? feriado.getDescripcion() : "Feriado");
                }
            }
        }
    }

    private void registrar(CodigoMercado codigo, String nombre, String zona,
                           int aperturaHora, int aperturaMinuto, int cierreHora, int cierreMinuto) {
        mercados.put(codigo, new Configuracion(codigo, nombre, ZoneId.of(zona),
                HorarioOperacion.de(LocalTime.of(aperturaHora, aperturaMinuto),
                        LocalTime.of(cierreHora, cierreMinuto))));
    }

    @Override
    public List<Mercado> listar() {
        List<Mercado> resultado = new ArrayList<>();
        mercados.values().forEach(configuracion -> resultado.add(construir(configuracion)));
        return resultado;
    }

    @Override
    public Optional<Mercado> buscarPorCodigo(CodigoMercado codigo) {
        Configuracion configuracion = mercados.get(codigo);
        return configuracion == null ? Optional.empty() : Optional.of(construir(configuracion));
    }

    @Override
    public List<RestriccionMercadoListado> listarTodas() {
        return mercados.values().stream()
                .flatMap(configuracion -> configuracion.restricciones.values().stream()
                        .map(restriccion -> new RestriccionMercadoListado(restriccion.id(),
                                configuracion.codigo.name(), restriccion.motivo(),
                                !configuracion.restriccionesDadasDeBaja.contains(restriccion.id()))))
                .sorted(Comparator.comparing(RestriccionMercadoListado::mercado)
                        .thenComparing(RestriccionMercadoListado::id))
                .toList();
    }

    private Mercado construir(Configuracion configuracion) {
        CalendarioFeriados.Builder feriados = CalendarioFeriados.builder();
        configuracion.feriados.forEach((fecha, descripcion) ->
                feriados.agregarFeriado(configuracion.codigo, fecha, descripcion));
        List<RestriccionMercado> vigentes = configuracion.restricciones.entrySet().stream()
                .filter(entrada -> !configuracion.restriccionesDadasDeBaja.contains(entrada.getKey()))
                .map(Map.Entry::getValue)
                .toList();
        return Mercado.conDiasHabilesEstandar(configuracion.codigo, configuracion.nombre,
                configuracion.zonaHoraria, configuracion.horario, feriados.construir(), vigentes);
    }

    @Override
    public void actualizarHorario(CodigoMercado codigo, String zonaHoraria,
                                  LocalTime apertura, LocalTime cierre) {
        Configuracion configuracion = exigir(codigo);
        configuracion.zonaHoraria = ZoneId.of(zonaHoraria);
        configuracion.horario = HorarioOperacion.de(apertura, cierre);
    }

    @Override
    public void agregarFeriado(CodigoMercado codigo, LocalDate fecha, String descripcion) {
        exigir(codigo).feriados.put(fecha, descripcion);
    }

    @Override
    public boolean eliminarFeriado(CodigoMercado codigo, LocalDate fecha) {
        return exigir(codigo).feriados.remove(fecha) != null;
    }

    @Override
    public UUID agregarRestriccion(CodigoMercado codigo, String motivo,
                                   Instant iniciaEn, Instant terminaEn) {
        RestriccionMercado restriccion = RestriccionMercado.nueva(iniciaEn, terminaEn, motivo);
        Configuracion configuracion = exigir(codigo);
        configuracion.restricciones.put(restriccion.id(), restriccion);
        configuracion.restriccionesDadasDeBaja.remove(restriccion.id());
        return restriccion.id();
    }

    @Override
    public boolean desactivarRestriccion(CodigoMercado codigo, UUID id) {
        Configuracion configuracion = exigir(codigo);
        if (!configuracion.restricciones.containsKey(id)) {
            return false;
        }
        configuracion.restriccionesDadasDeBaja.add(id);
        return true;
    }

    private Configuracion exigir(CodigoMercado codigo) {
        Configuracion configuracion = mercados.get(codigo);
        if (configuracion == null) {
            throw new MercadoNoEncontradoException(codigo.name());
        }
        return configuracion;
    }

    private static final class Configuracion {
        private final CodigoMercado codigo;
        private final String nombre;
        private ZoneId zonaHoraria;
        private HorarioOperacion horario;
        private final Map<LocalDate, String> feriados = new HashMap<>();
        private final Map<UUID, RestriccionMercado> restricciones = new HashMap<>();
        private final Set<UUID> restriccionesDadasDeBaja = new HashSet<>();

        private Configuracion(CodigoMercado codigo, String nombre, ZoneId zonaHoraria,
                              HorarioOperacion horario) {
            this.codigo = codigo;
            this.nombre = nombre;
            this.zonaHoraria = zonaHoraria;
            this.horario = horario;
        }
    }
}
