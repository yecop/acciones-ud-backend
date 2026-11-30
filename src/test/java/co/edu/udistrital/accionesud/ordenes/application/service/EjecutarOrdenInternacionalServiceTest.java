package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.ordenes.domain.model.TransaccionSimulada;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker.BrokerOrdenesInternacionalSimuladoAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.EjecucionInternacionalEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** SCRUM-44: caso de uso, idempotencia, eventos y trazabilidad de la ejecución internacional. */
class EjecutarOrdenInternacionalServiceTest {

    private static final Instant INSTANTE = Instant.parse("2026-11-29T10:15:30Z");
    private static final Clock RELOJ = Clock.fixed(INSTANTE, ZoneOffset.UTC);
    private static final String TRAZA = "0f1e2d3c-4b5a-4968-8776-655443322110";

    private final Trazas trazas = new Trazas();
    private final AuditoriaEnMemoriaAdapter auditoria = new AuditoriaEnMemoriaAdapter();
    private final List<EventoDominio> eventos = new CopyOnWriteArrayList<>();
    private final PublicadorEventosPort publicador = eventos::add;
    private final EjecucionInternacionalEnMemoriaAdapter repositorio =
            new EjecucionInternacionalEnMemoriaAdapter();
    private final Map<String, PrecioSimulacion> cotizaciones = new HashMap<>();
    private final BrokerOrdenesInternacionalSimuladoAdapter broker =
            new BrokerOrdenesInternacionalSimuladoAdapter((ticker, obligatoria) -> {
                PrecioSimulacion cotizacion = cotizaciones.get(ticker);
                if (cotizacion == null) {
                    return new PrecioSimulacion(ticker, "LSE", new BigDecimal("175.50"),
                            INSTANTE.minusSeconds(60), false, null, null, true, null);
                }
                return cotizacion;
            }, RELOJ, trazas);

    @Test
    void segundoEnvioNoCreaSegundaOrdenNiSegundoEvento() {
        EjecutarOrdenInternacionalService servicio = servicio();
        SolicitudEjecucionInternacional solicitud = solicitud(UUID.randomUUID(), "HSBA");

        ResultadoEjecucionInternacional primero = servicio.ejecutar(solicitud);
        ResultadoEjecucionInternacional segundo = servicio.ejecutar(solicitud);

        assertThat(segundo).isEqualTo(primero);
        assertThat(primero.simulada()).isTrue();
        assertThat(primero.estado()).isEqualTo(OrdenBroker.Estado.EJECUTADA);
        assertThat(broker.envios()).isEqualTo(1);
        assertThat(repositorio.numeroEjecuciones(solicitud.ordenId())).isEqualTo(1);
        assertThat(eventos).hasSize(1);
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void trasReinicioDelAdaptadorNoSeReejecuta() {
        EjecutarOrdenInternacionalService primero = servicio();
        SolicitudEjecucionInternacional solicitud = solicitud(UUID.randomUUID(), "HSBA");
        ResultadoEjecucionInternacional esperado = primero.ejecutar(solicitud);

        BrokerOrdenesInternacionalSimuladoAdapter nuevoBroker = nuevoBroker();
        EjecutarOrdenInternacionalService segundo = servicio(nuevoBroker, nuevoBroker);
        ResultadoEjecucionInternacional repetido = segundo.ejecutar(solicitud);

        assertThat(nuevoBroker.envios()).isZero();
        assertThat(repetido).isEqualTo(esperado);
        assertThat(eventos).hasSize(1);
    }

    @Test
    void dosHilosConcurrentesSoloUnaEjecucionYUnEvento() throws Exception {
        EjecutarOrdenInternacionalService servicio = servicio();
        SolicitudEjecucionInternacional solicitud = solicitud(UUID.randomUUID(), "BHP");
        CountDownLatch inicio = new CountDownLatch(1);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try {
            List<Future<ResultadoEjecucionInternacional>> resultados = IntStream.range(0, 2)
                    .mapToObj(i -> hilos.submit(() -> {
                        inicio.await();
                        return servicio.ejecutar(solicitud);
                    }))
                    .toList();
            inicio.countDown();
            assertThat(resultados.get(0).get()).isEqualTo(resultados.get(1).get());
        } finally {
            hilos.shutdownNow();
        }
        assertThat(repositorio.numeroEjecuciones(solicitud.ordenId())).isEqualTo(1);
        assertThat(repositorio.buscarTransaccion(solicitud.ordenId())).isPresent();
        assertThat(eventos).hasSize(1);
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void traceIdSeConservaEnEjecucionYEvento() {
        EjecutarOrdenInternacionalService servicio = servicio();
        SolicitudEjecucionInternacional solicitud = solicitud(UUID.randomUUID(), "HSBA");

        ResultadoEjecucionInternacional resultado = servicio.ejecutar(solicitud);

        assertThat(resultado.traceId()).isEqualTo(TRAZA);
        assertThat(repositorio.buscarTransaccion(solicitud.ordenId()).orElseThrow().traceId())
                .isEqualTo(TRAZA);
        assertThat(eventos).singleElement()
                .isInstanceOfSatisfying(Eventos.OrdenEjecutada.class,
                        evento -> assertThat(evento.metadatos().traceId()).isEqualTo(TRAZA));
        assertThat(auditoria.registros()).singleElement()
                .extracting(registro -> registro.traceId()).isEqualTo(TRAZA);
    }

    @Test
    void reintentoConservaElTraceIdPersistido() {
        EjecutarOrdenInternacionalService servicio = servicio();
        SolicitudEjecucionInternacional solicitud = solicitud(UUID.randomUUID(), "HSBA");
        servicio.ejecutar(solicitud);
        trazas.trace = "otro-trace-de-la-peticion";

        ResultadoEjecucionInternacional repetido = servicio.ejecutar(solicitud);

        assertThat(repetido.traceId()).isEqualTo(TRAZA);
        assertThat(repositorio.buscarTransaccion(solicitud.ordenId()).orElseThrow().traceId())
                .isEqualTo(TRAZA);
        assertThat(eventos).hasSize(1);
    }

    @Test
    void mercadoCerradoSimulaYAuditaElEstado() {
        cotizaciones.put("HSBA", new PrecioSimulacion("HSBA", "LSE", new BigDecimal("175.50"),
                INSTANTE.minusSeconds(60), false, null, null, false, null));
        EjecutarOrdenInternacionalService servicio = servicio();

        ResultadoEjecucionInternacional resultado =
                servicio.ejecutar(solicitud(UUID.randomUUID(), "HSBA"));

        assertThat(resultado.simulada()).isTrue();
        assertThat(auditoria.registros()).singleElement()
                .satisfies(registro -> assertThat(registro.detalle())
                        .containsEntry("mercadoAbierto", "false")
                        .containsEntry("simulada", "true"));
    }

    @Test
    void transaccionRealPreviaSeRechazaSinLlamarAlBroker() {
        EjecucionInternacionalEnMemoriaAdapter conReal = new EjecucionInternacionalEnMemoriaAdapter() {
            @Override
            public boolean existeTransaccion(UUID ordenId) {
                return true;
            }
        };
        BrokerFalso brokerFalso = new BrokerFalso(OrdenBroker.Estado.EJECUTADA);
        EjecutarOrdenInternacionalService servicio = new EjecutarOrdenInternacionalService(
                brokerFalso, broker, conReal, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, trazas, RELOJ), publicador, trazas);

        ValidacionException error = catchThrowableOfType(
                () -> servicio.ejecutar(solicitud(UUID.randomUUID(), "HSBA")), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo).contains("orden");
        assertThat(brokerFalso.envios()).isZero();
        assertThat(eventos).isEmpty();
        assertThat(conReal.numeroEjecuciones(UUID.randomUUID())).isZero();
    }

    @Test
    void rechazoDelBrokerNoPersisteEjecucionNiEvento() {
        BrokerFalso brokerFalso = new BrokerFalso(OrdenBroker.Estado.RECHAZADA);
        EjecutarOrdenInternacionalService servicio = new EjecutarOrdenInternacionalService(
                brokerFalso, broker, repositorio, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, trazas, RELOJ), publicador, trazas);
        UUID ordenId = UUID.randomUUID();

        ResultadoEjecucionInternacional resultado =
                servicio.ejecutar(solicitud(ordenId, "HSBA"));

        assertThat(resultado.estado()).isEqualTo(OrdenBroker.Estado.RECHAZADA);
        assertThat(resultado.simulada()).isFalse();
        assertThat(resultado.motivoRechazo()).isEqualTo("rechazada por el broker");
        assertThat(brokerFalso.envios()).isEqualTo(1);
        assertThat(repositorio.numeroEjecuciones(ordenId)).isZero();
        assertThat(repositorio.buscarTransaccion(ordenId)).isEmpty();
        assertThat(eventos).isEmpty();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    void precioExplicitoNoPositivoSeRechaza() {
        EjecutarOrdenInternacionalService servicio = servicio();
        SolicitudEjecucionInternacional limite = new SolicitudEjecucionInternacional(
                UUID.randomUUID(), UUID.randomUUID(), "HSBA", OrdenBroker.Lado.COMPRA, 1,
                OrdenBroker.Tipo.LIMIT, BigDecimal.ZERO, null, null);

        ValidacionException error = catchThrowableOfType(
                () -> servicio.ejecutar(limite), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("precioLimite");
        assertThat(broker.envios()).isZero();
        assertThat(eventos).isEmpty();
    }

    @Test
    void fillRepetidoNoSumaDosVeces() {
        UUID ordenId = UUID.randomUUID();
        EjecucionSimulada ejecucion = new EjecucionSimulada(ordenId, "int-sim-LSE-" + ordenId + "-1",
                "LSE", 2, new BigDecimal("175.5000"), INSTANTE, TRAZA, true);

        assertThat(repositorio.guardarEjecucion(ejecucion)).isTrue();
        assertThat(repositorio.guardarEjecucion(ejecucion)).isFalse();
        assertThat(repositorio.numeroEjecuciones(ordenId)).isEqualTo(1);

        repositorio.guardarTransaccion(new TransaccionSimulada(UUID.randomUUID(), ordenId, 2,
                ejecucion.precio(), INSTANTE, ejecucion.idEjecucionExterna(), TRAZA, true));
        repositorio.guardarTransaccion(new TransaccionSimulada(UUID.randomUUID(), ordenId, 2,
                ejecucion.precio(), INSTANTE, ejecucion.idEjecucionExterna(), "trace-repetido", true));
        TransaccionSimulada guardada = repositorio.buscarTransaccion(ordenId).orElseThrow();
        assertThat(guardada.cantidad()).isEqualTo(2);
        assertThat(guardada.precio()).isEqualByComparingTo("175.5000");
        assertThat(guardada.traceId()).isEqualTo(TRAZA);
        assertThat(guardada.simulada()).isTrue();
    }

    private EjecutarOrdenInternacionalService servicio() {
        return servicio(broker, broker);
    }

    private EjecutarOrdenInternacionalService servicio(BrokerOrdenesPort brokerPort,
                                                       ProveedorEjecucionesSimuladasPort proveedor) {
        return new EjecutarOrdenInternacionalService(brokerPort, proveedor, repositorio,
                new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, trazas, RELOJ), publicador, trazas);
    }

    private BrokerOrdenesInternacionalSimuladoAdapter nuevoBroker() {
        return new BrokerOrdenesInternacionalSimuladoAdapter((ticker, obligatoria) ->
                new PrecioSimulacion(ticker, "LSE", new BigDecimal("175.50"),
                        INSTANTE.minusSeconds(60), false, null, null, true, null), RELOJ, trazas);
    }

    private static SolicitudEjecucionInternacional solicitud(UUID ordenId, String ticker) {
        return new SolicitudEjecucionInternacional(ordenId, UUID.randomUUID(), ticker,
                OrdenBroker.Lado.COMPRA, 2, OrdenBroker.Tipo.MARKET, null, null, null);
    }

    private static final class Trazas implements TrazabilidadPort {
        private String trace = TRAZA;

        @Override
        public String traceIdActual() {
            return trace;
        }
    }

    private static final class BrokerFalso implements BrokerOrdenesPort {
        private final List<OrdenBroker.Solicitud> solicitudes = new CopyOnWriteArrayList<>();
        private final OrdenBroker.Estado estado;

        private BrokerFalso(OrdenBroker.Estado estado) {
            this.estado = estado;
        }

        private int envios() {
            return solicitudes.size();
        }

        @Override
        public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
            solicitudes.add(solicitud);
            return new OrdenBroker.Respuesta("ext-" + solicitud.idCliente(), solicitud.idCliente(),
                    estado, estado == OrdenBroker.Estado.RECHAZADA ? 0 : solicitud.cantidad(),
                    estado == OrdenBroker.Estado.RECHAZADA ? null : BigDecimal.ONE,
                    estado == OrdenBroker.Estado.RECHAZADA ? "rechazada por el broker" : null);
        }

        @Override
        public Optional<OrdenBroker.Respuesta> consultar(String idCliente) {
            return Optional.empty();
        }

        @Override
        public OrdenBroker.Respuesta cancelar(String idCliente) {
            throw new IllegalStateException("No usado por estas pruebas");
        }
    }
}
