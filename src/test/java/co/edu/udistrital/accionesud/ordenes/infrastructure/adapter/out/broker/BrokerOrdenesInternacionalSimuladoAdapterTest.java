package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker;

import co.edu.udistrital.accionesud.mercado.domain.exception.ProveedorNoDisponibleException;
import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** SCRUM-44: contrato, mercados, precios e idempotencia del broker simulado internacional. */
class BrokerOrdenesInternacionalSimuladoAdapterTest {

    private static final Instant INSTANTE = Instant.parse("2026-11-29T10:15:30Z");
    private static final Clock RELOJ = Clock.fixed(INSTANTE, ZoneOffset.UTC);
    private static final String TRAZA = "0f1e2d3c-4b5a-4968-8776-655443322110";
    private static final TrazabilidadPort TRAZAS = () -> TRAZA;

    private final Map<String, PrecioSimulacion> cotizaciones = new HashMap<>();
    private final PrecioSimulacionPort precios = (ticker, obligatoria) -> {
        PrecioSimulacion cotizacion = cotizaciones.get(ticker);
        if (cotizacion == null && obligatoria) {
            throw new ProveedorNoDisponibleException("Sin cotización en caché para " + ticker);
        }
        return cotizacion;
    };

    @Test
    void mercadosInternacionalesResuelvenPrecioYEstado() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175.50", true);
        cotizar("7203", "TSE", "2800", true);
        cotizar("BHP", "ASX", "45.20", true);

        for (String[] caso : List.of(new String[]{"HSBA", "LSE"}, new String[]{"7203", "TSE"},
                new String[]{"BHP", "ASX"})) {
            OrdenBroker.Respuesta respuesta = broker.enviar(solicitud(UUID.randomUUID(), caso[0]));
            assertThat(respuesta.estado()).isEqualTo(OrdenBroker.Estado.EJECUTADA);
            assertThat(respuesta.idExterno()).startsWith("ord-int-sim-" + caso[1] + "-");
            assertThat(respuesta.precioPromedio()).isPositive();
        }
    }

    @Test
    void enviarDevuelveEjecutadaConFillUnico() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175.50", true);
        UUID ordenId = UUID.randomUUID();

        OrdenBroker.Respuesta respuesta = broker.enviar(solicitud(ordenId, "HSBA"));

        assertThat(respuesta.estado()).isEqualTo(OrdenBroker.Estado.EJECUTADA);
        assertThat(respuesta.cantidadEjecutada()).isEqualTo(2);
        assertThat(broker.obtener(ordenId.toString()))
                .get().extracting(EjecucionSimulada::cantidad).isEqualTo(2);
    }

    @Test
    void tickerDeMercadoNoInternacionalSeRechazaSinEjecutar() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("AAPL", "NASDAQ", "175.50", true);

        ValidacionException error = catchThrowableOfType(
                () -> broker.enviar(solicitud(UUID.randomUUID(), "AAPL")), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo).contains("mercado");
        assertThat(broker.ordenesRegistradas()).isZero();
        assertThat(broker.envios()).isZero();
    }

    @Test
    void tickerConSufijoEnganosoNoSeEjecuta() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA.L", "NYSE", "175.50", true);

        assertThatThrownByMercado(() -> broker.enviar(solicitud(UUID.randomUUID(), "HSBA.L")));
        assertThat(broker.ordenesRegistradas()).isZero();
    }

    @Test
    void mercadoDesconocidoSeRechazaConValidacionException() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("XYZ", "XYZ", "10", true);

        assertThatThrownByMercado(() -> broker.enviar(solicitud(UUID.randomUUID(), "XYZ")));
        assertThat(broker.ordenesRegistradas()).isZero();
    }

    @Test
    void mercadoSinCotizacionNoSeEjecuta() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", null, true);

        assertThat(catchThrowable(
                () -> broker.enviar(solicitud(UUID.randomUUID(), "HSBA"))))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThat(broker.ordenesRegistradas()).isZero();
    }

    @Test
    void proveedorSinCotizacionSeTraduceAErrorDeBroker() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();

        assertThat(catchThrowable(
                () -> broker.enviar(solicitud(UUID.randomUUID(), "HSBA"))))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class)
                .hasCauseInstanceOf(ProveedorNoDisponibleException.class);
        assertThat(broker.ordenesRegistradas()).isZero();
    }

    @Test
    void tiposDeOrdenUsanSuPrecio() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175", true);

        assertThat(precioDe(broker, OrdenBroker.Tipo.MARKET, null, null))
                .isEqualByComparingTo("175.0000");
        assertThat(precioDe(broker, OrdenBroker.Tipo.LIMIT, new BigDecimal("180.12345"), null))
                .isEqualByComparingTo("180.1235");
        assertThat(precioDe(broker, OrdenBroker.Tipo.STOP_LOSS, null, new BigDecimal("170")))
                .isEqualByComparingTo("170.0000");
        assertThat(precioDe(broker, OrdenBroker.Tipo.TAKE_PROFIT, null, new BigDecimal("171")))
                .isEqualByComparingTo("171.0000");
    }

    @Test
    void consultaDevuelveElEstadoEnviado() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175.50", true);
        UUID ordenId = UUID.randomUUID();
        OrdenBroker.Respuesta enviada = broker.enviar(solicitud(ordenId, "HSBA"));

        Optional<OrdenBroker.Respuesta> consultada = broker.consultar(ordenId.toString());

        assertThat(consultada).contains(enviada);
        assertThat(broker.consultar(UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    void estadoFinalNoSeDegrada() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("BHP", "ASX", "45.20", true);
        UUID ordenId = UUID.randomUUID();
        broker.enviar(solicitud(ordenId, "BHP"));

        broker.fijarEstado(ordenId.toString(), OrdenBroker.Estado.CANCELADA, 2, BigDecimal.ONE);
        OrdenBroker.Respuesta cancelada = broker.cancelar(ordenId.toString());

        assertThat(cancelada.estado()).isEqualTo(OrdenBroker.Estado.EJECUTADA);
        assertThat(cancelada.cantidadEjecutada()).isEqualTo(2);
        assertThat(cancelada.precioPromedio()).isEqualByComparingTo("45.2000");
    }

    @Test
    void fijarEstadoNoDegradaEstadoFinal() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("BHP", "ASX", "45.20", true);
        UUID ordenId = UUID.randomUUID();
        OrdenBroker.Respuesta enviada = broker.enviar(solicitud(ordenId, "BHP"));

        broker.fijarEstado(ordenId.toString(), OrdenBroker.Estado.RECHAZADA, 0, null);

        assertThat(broker.consultar(ordenId.toString())).contains(enviada);
    }

    @Test
    void mercadoCerradoSimulaYRegistraElEstado() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175.50", false);
        UUID ordenId = UUID.randomUUID();

        OrdenBroker.Respuesta respuesta = broker.enviar(solicitud(ordenId, "HSBA"));

        assertThat(respuesta.estado()).isEqualTo(OrdenBroker.Estado.EJECUTADA);
        assertThat(broker.obtener(ordenId.toString()).orElseThrow().mercadoAbierto()).isFalse();
    }

    @Test
    void identificadoresSonDeterministasTrasReinicio() {
        cotizar("7203", "TSE", "2800", true);
        UUID ordenId = UUID.randomUUID();
        BrokerOrdenesInternacionalSimuladoAdapter primero = broker();
        BrokerOrdenesInternacionalSimuladoAdapter segundo = broker();

        OrdenBroker.Respuesta primera = primero.enviar(solicitud(ordenId, "7203"));
        OrdenBroker.Respuesta segunda = segundo.enviar(solicitud(ordenId, "7203"));
        EjecucionSimulada fillUno = primero.obtener(ordenId.toString()).orElseThrow();
        EjecucionSimulada fillDos = segundo.obtener(ordenId.toString()).orElseThrow();

        assertThat(segunda).isEqualTo(primera);
        assertThat(fillDos.idEjecucionExterna()).isEqualTo(fillUno.idEjecucionExterna())
                .isEqualTo("int-sim-TSE-" + ordenId + "-1");
        assertThat(fillDos.ejecutadaEn()).isEqualTo(fillUno.ejecutadaEn()).isEqualTo(INSTANTE);
        assertThat(fillDos.traceId()).isEqualTo(TRAZA);
    }

    @Test
    void segundoEnvioNoCreaSegundaOrdenNiSegundoEvento() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175.50", true);
        UUID ordenId = UUID.randomUUID();

        OrdenBroker.Respuesta primera = broker.enviar(solicitud(ordenId, "HSBA"));
        OrdenBroker.Respuesta segunda = broker.enviar(solicitud(ordenId, "HSBA"));

        assertThat(segunda).isEqualTo(primera);
        assertThat(broker.envios()).isEqualTo(1);
        assertThat(broker.ordenesRegistradas()).isEqualTo(1);
        assertThat(broker.obtener(ordenId.toString())).isPresent();
    }

    @Test
    void dosHilosConcurrentesSoloUnaEjecucion() throws Exception {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("BHP", "ASX", "45.20", true);
        UUID ordenId = UUID.randomUUID();
        CountDownLatch inicio = new CountDownLatch(1);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try {
            List<Future<OrdenBroker.Respuesta>> resultados = java.util.stream.IntStream.range(0, 2)
                    .mapToObj(i -> hilos.submit(() -> {
                        inicio.await();
                        return broker.enviar(solicitud(ordenId, "BHP"));
                    }))
                    .toList();
            inicio.countDown();
            assertThat(resultados.get(0).get()).isEqualTo(resultados.get(1).get());
        } finally {
            hilos.shutdownNow();
        }
        assertThat(broker.envios()).isEqualTo(1);
        assertThat(broker.ordenesRegistradas()).isEqualTo(1);
    }

    @Test
    void cancelacionDeOrdenDesconocidaFallaSinEstado() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();

        assertThatThrownBy(() -> broker.cancelar(UUID.randomUUID().toString()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(broker.ordenesRegistradas()).isZero();
    }

    @Test
    void registroDeEjecucionTieneIdCantidadPrecioYHora() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("7203", "TSE", "2800", true);
        UUID ordenId = UUID.randomUUID();

        broker.enviar(new OrdenBroker.Solicitud(ordenId.toString(), "7203", OrdenBroker.Lado.COMPRA,
                3, OrdenBroker.Tipo.MARKET, null, null));
        EjecucionSimulada ejecucion = broker.obtener(ordenId.toString()).orElseThrow();

        assertThat(ejecucion.ordenId()).isEqualTo(ordenId);
        assertThat(ejecucion.idEjecucionExterna()).isEqualTo("int-sim-TSE-" + ordenId + "-1");
        assertThat(ejecucion.mercadoCodigo()).isEqualTo("TSE");
        assertThat(ejecucion.cantidad()).isEqualTo(3);
        assertThat(ejecucion.precio()).isEqualByComparingTo("2800.0000");
        assertThat(ejecucion.ejecutadaEn()).isEqualTo(INSTANTE);
        assertThat(ejecucion.traceId()).isEqualTo(TRAZA);
    }

    @Test
    void respuestaDelBrokerMantieneSuContrato() {
        assertThat(java.util.Arrays.stream(OrdenBroker.Respuesta.class.getRecordComponents())
                .map(RecordComponent::getName))
                .containsExactly("idExterno", "idCliente", "estado", "cantidadEjecutada",
                        "precioPromedio", "motivoRechazo");
    }

    @Test
    void brokerCaidoRechazaSinRegistrar() {
        BrokerOrdenesInternacionalSimuladoAdapter broker = broker();
        cotizar("HSBA", "LSE", "175.50", true);
        broker.simularCaida(true);

        assertThatThrownBy(() -> broker.enviar(solicitud(UUID.randomUUID(), "HSBA")))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThat(broker.ordenesRegistradas()).isZero();
    }

    private static void assertThatThrownByMercado(org.assertj.core.api.ThrowableAssert.ThrowingCallable accion) {
        ValidacionException error = catchThrowableOfType(accion, ValidacionException.class);
        assertThat(error).isNotNull();
        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo).contains("mercado");
    }

    private BigDecimal precioDe(BrokerOrdenesInternacionalSimuladoAdapter broker, OrdenBroker.Tipo tipo,
                                BigDecimal limite, BigDecimal stop) {
        UUID ordenId = UUID.randomUUID();
        return broker.enviar(new OrdenBroker.Solicitud(ordenId.toString(), "HSBA", OrdenBroker.Lado.COMPRA,
                1, tipo, limite, stop)).precioPromedio();
    }

    private static OrdenBroker.Solicitud solicitud(UUID ordenId, String ticker) {
        return new OrdenBroker.Solicitud(ordenId.toString(), ticker, OrdenBroker.Lado.COMPRA,
                2, OrdenBroker.Tipo.MARKET, null, null);
    }

    private void cotizar(String ticker, String mercado, String precio, boolean abierto) {
        BigDecimal valor = precio == null ? null : new BigDecimal(precio);
        cotizaciones.put(ticker, new PrecioSimulacion(ticker, mercado, valor,
                INSTANTE.minusSeconds(60), false, null, null, abierto, null));
    }

    private BrokerOrdenesInternacionalSimuladoAdapter broker() {
        return new BrokerOrdenesInternacionalSimuladoAdapter(precios, RELOJ, TRAZAS);
    }
}
