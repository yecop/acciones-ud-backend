package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.ordenes.application.service.EnviarOrdenAlpacaService;
import co.edu.udistrital.accionesud.ordenes.application.service.ReconciliarOrdenesService;
import co.edu.udistrital.accionesud.ordenes.application.service.SincronizadorOrdenesService;
import co.edu.udistrital.accionesud.ordenes.domain.exception.BrokerOrdenesIncertidumbreException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenAlpacaRechazadaException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoPendienteParaEnvioException;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca.AlpacaOrdenesAdapter.Espera;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenAlpacaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.SingleFlightLocalAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.config.AlpacaOrdenesBeansConfig;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.broker.BrokerOrdenesSimuladoAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.config.CompartidoBeansConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Matriz SCRUM-43 contra WireMock (nunca contra Alpaca sandbox). Cubre éxito, rechazo, timeout,
 * reintento, duplicado idempotente, reconciliación, fills reales, redacción y concurrencia.
 */
class AlpacaOrdenesWireMockTest {

    private static final String CLAVE = "<ALPACA_API_KEY>";
    private static final String SECRETO = "<ALPACA_API_SECRET>";
    private static final String RUTA_POST = "/v2/orders";
    private static final String RUTA_GET = "/v2/orders:by_client_order_id";

    static final WireMockServer alpaca = new WireMockServer(options().dynamicPort());

    private RelojMutable reloj;
    private AlpacaOrdenesProperties config;
    private OrdenAlpacaEnMemoriaAdapter repositorio;
    private AuditoriaEnMemoriaAdapter auditoriaMemoria;
    private List<EventoDominio> eventos;
    private List<Duration> esperas;
    private List<String> trazasWorker;
    private AlpacaOrdenesAdapter adaptador;
    private EnviarOrdenAlpacaService servicio;
    private ReconciliarOrdenesService reconciliador;
    private SincronizadorOrdenesService sincronizador;
    private UUID idOrden;
    private OrdenLocal orden;

    @BeforeAll
    static void iniciar() {
        alpaca.start();
    }

    @AfterAll
    static void detener() {
        alpaca.stop();
    }

    @BeforeEach
    void preparar() {
        alpaca.resetAll();
        reloj = new RelojMutable(Instant.parse("2026-01-01T00:00:00Z"));
        config = new AlpacaOrdenesProperties();
        config.setBaseUrl(alpaca.baseUrl());
        config.setApiKey(CLAVE);
        config.setApiSecret(SECRETO);
        config.setTimeoutMs(5000);
        repositorio = new OrdenAlpacaEnMemoriaAdapter(reloj);
        auditoriaMemoria = new AuditoriaEnMemoriaAdapter();
        eventos = new ArrayList<>();
        esperas = new ArrayList<>();
        trazasWorker = new ArrayList<>();
        reiniciarComponentes();
        idOrden = UUID.randomUUID();
        orden = new OrdenLocal(idOrden, UUID.randomUUID(), 1, UUID.randomUUID(), "AAPL",
                OrdenBroker.Lado.COMPRA, 2, OrdenBroker.Tipo.MARKET, null, null, "trace-prueba");
    }

    /** Recrea el adaptador sobre el MISMO repositorio: simula un reinicio del proceso. */
    private void reiniciarComponentes() {
        Espera espera = duracion -> esperas.add(duracion);
        adaptador = new AlpacaOrdenesAdapter(HttpClient.newHttpClient(), new ObjectMapper(), config, reloj,
                espera, new SingleFlightLocalAdapter(), repositorio, registrador());
        sincronizador = new SincronizadorOrdenesService(repositorio, eventos::add, registrador(),
                () -> "trace-prueba", reloj);
        servicio = new EnviarOrdenAlpacaService(new TransaccionLocalAdapter(), repositorio, adaptador,
                adaptador::consultarFills, adaptador::ultimoEstado, sincronizador, eventos::add,
                registrador(), () -> "trace-prueba", reloj);
        reconciliador = new ReconciliarOrdenesService(new TransaccionLocalAdapter(), repositorio, adaptador,
                adaptador::consultarFills, adaptador::ultimoEstado, eventos::add, auditoriaMemoria,
                trazasWorker::add, reloj);
    }

    private RegistradorAuditoria registrador() {
        return new RegistradorAuditoria(auditoriaMemoria, () -> "trace-prueba", reloj);
    }

    // ------------------------------------------------------------------ stubs

    private void postRespuesta(int estado, String cuerpo) {
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withStatus(estado).withBody(cuerpo)));
    }

    private void postOk(String id, String estado, String cantidad) {
        postRespuesta(200, orden(id, estado, cantidad));
    }

    private void getRespuesta(int estado, String cuerpo) {
        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .withQueryParam("client_order_id", equalTo(idOrden.toString()))
                .willReturn(aResponse().withStatus(estado).withBody(cuerpo)));
    }

    private void getOk(String id, String estado, String cantidad) {
        getRespuesta(200, orden(id, estado, cantidad));
    }

    private void getNoEncontrada() {
        getRespuesta(404, "{\"code\":\"not_found\",\"message\":\"no existe\"}");
    }

    private void fillsOk(String cuerpo) {
        alpaca.stubFor(get(urlEqualTo(RUTA_POST + "/ord-2/fills")).willReturn(okJson(cuerpo)));
    }

    private String orden(String id, String estado, String cantidad) {
        return "{\"id\":" + (id == null ? "null" : "\"" + id + "\"")
                + ",\"client_order_id\":\"" + idOrden + "\",\"status\":\"" + estado + "\""
                + ",\"filled_qty\":\"" + cantidad + "\",\"filled_avg_price\":\"190.10\"}";
    }

    private static String fill(String id, String cantidad, String precio) {
        return "{\"id\":\"" + id + "\",\"qty\":\"" + cantidad + "\",\"price\":\"" + precio
                + "\",\"filled_at\":\"2026-01-01T00:00:00Z\"}";
    }

    private int posts() {
        return alpaca.findAll(postRequestedFor(urlEqualTo(RUTA_POST))).size();
    }

    private int gets() {
        return alpaca.findAll(getRequestedFor(urlPathEqualTo(RUTA_GET))).size();
    }

    // ------------------------------------------------------------------ tests

    @Test
    void enviarOrdenConRespuestaCorrectaSincronizaIdYEstado() {
        postOk("ord-1", "accepted", "0");

        OrdenBroker.Respuesta respuesta = servicio.enviar(orden);

        assertThat(respuesta.idExterno()).isEqualTo("ord-1");
        assertThat(repositorio.buscarIdExterno(idOrden.toString())).contains("ord-1");
        assertThat(repositorio.estadoExterno(idOrden.toString())).isEqualTo(EstadoExterno.ACCEPTED);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(2);
        assertThat(repositorio.enviadaAMercadoEn(idOrden.toString())).isNotNull();
        assertThat(repositorio.sincronizadoEn(idOrden.toString())).isNotNull();
        assertThat(posts()).isEqualTo(1);
        assertThat(gets()).isZero();
        assertThat(esperas).isEmpty();
        assertThat(auditoriaMemoria.registros()).extracting(r -> r.accion())
                .contains("ORDEN_CREADA", "ORDEN_ENVIADA", "ORDEN_ESTADO_SINCRONIZADO");
        assertThat(eventos()).anyMatch(e -> e instanceof Eventos.OrdenEstadoCambiado);
        alpaca.verify(postRequestedFor(urlEqualTo(RUTA_POST))
                .withHeader("APCA-API-KEY-ID", equalTo(CLAVE))
                .withHeader("APCA-API-SECRET-KEY", equalTo(SECRETO)));
    }

    @Test
    void siLaCancelacionGanaAntesDeRegistrarElIntentoNoSeHacePost() {
        OrdenAlpacaRepositoryPort repositorioCancelado = org.mockito.Mockito.mock(OrdenAlpacaRepositoryPort.class);
        when(repositorioCancelado.intentosEnvio(anyString())).thenReturn(0);
        when(repositorioCancelado.primerIntentoEn(anyString())).thenReturn(Optional.empty());
        when(repositorioCancelado.registrarIntento(anyString(), any(Instant.class))).thenReturn(0);
        var adaptadorTrasCancelacion = new AlpacaOrdenesAdapter(HttpClient.newHttpClient(), new ObjectMapper(), config,
                reloj, duracion -> esperas.add(duracion), new SingleFlightLocalAdapter(),
                repositorioCancelado, registrador());
        var solicitud = new OrdenBroker.Solicitud(idOrden.toString(), orden.ticker(), orden.lado(), orden.cantidad(),
                orden.tipo(), orden.precioLimite(), orden.precioStop());

        assertThatThrownBy(() -> adaptadorTrasCancelacion.enviar(solicitud))
                .isInstanceOf(OrdenNoPendienteParaEnvioException.class);

        assertThat(posts()).as("el registro condicional rechazó la orden cancelada antes del POST").isZero();
    }

    @Test
    void rechazo422NoSeReintentaYMarcaRechazada() {
        postRespuesta(422, "{\"code\":\"invalid_limit_price\",\"message\":\"precio no válido\"}");

        assertThatThrownBy(() -> servicio.enviar(orden)).isInstanceOf(OrdenAlpacaRechazadaException.class);

        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(6);
        assertThat(repositorio.estadoExterno(idOrden.toString())).isEqualTo(EstadoExterno.REJECTED);
        assertThat(repositorio.motivo(idOrden.toString())).contains("invalid_limit_price");
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "RECHAZADO".equals(r.accion()));
        assertThat(eventos()).anyMatch(e -> e instanceof Eventos.OrdenEstadoCambiado
                && "rejected".equals(((Eventos.OrdenEstadoCambiado) e).estadoNuevo()));
    }

    @Test
    void timeoutConAceptacionPerdidaSeReconciliaSinDuplicar() {
        config.setTimeoutMs(200);
        reiniciarComponentes();
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse()
                .withFixedDelay(700).withFault(Fault.EMPTY_RESPONSE)));
        getOk("ord-2", "filled", "2");
        fillsOk("[" + fill("fill-2", "2", "190.10") + "]");

        OrdenBroker.Respuesta respuesta = servicio.enviar(orden);

        assertThat(respuesta.idExterno()).isEqualTo("ord-2");
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(11);
        assertThat(repositorio.fills(idOrden.toString())).extracting(f -> f.idExterno()).containsExactly("fill-2");
        assertThat(posts()).as("reenvio-incierto=false: un solo POST").isEqualTo(1);
        UUID esperado = SincronizadorOrdenesService.idDeterminista("alpaca-ejecucion:fill-2");
        assertThat(eventos()).filteredOn(e -> e instanceof Eventos.OrdenEjecutada)
                .extracting(e -> e.metadatos().id()).containsExactly(esperado);
    }

    @Test
    void timeoutCon404NoReenviaPorDefectoYQuedaEnRevision() {
        alpaca.stubFor(post(urlEqualTo(RUTA_POST))
                .willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
        getNoEncontrada();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);

        assertThat(posts()).isEqualTo(1);
        assertThat(gets()).isEqualTo(3);
        assertThat(esperas).hasSize(2);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(8);
        assertThat(repositorio.estadoExterno(idOrden.toString())).isEqualTo(EstadoExterno.UNKNOWN);
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "INTENTO_ENVIO".equals(r.accion())
                && "parar".equals(r.detalle().get("decision")));
    }

    @Test
    void reenvioHabilitadoTrasVentanaY404UsaMismoClientOrderId() throws Exception {
        config.setReenvioIncierto(true);
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).inScenario("reenvio")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)).willSetStateTo("segundo"));
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).inScenario("reenvio")
                .whenScenarioStateIs("segundo")
                .willReturn(aResponse().withBody(orden("ord-3", "accepted", "0"))));
        getNoEncontrada();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);
        assertThat(posts()).isEqualTo(1);

        // Simula reinicio: mismo repositorio, relojAvanzado y un adaptador nuevo.
        reloj.avanzar(Duration.ofMinutes(6));
        reiniciarComponentes();
        servicio.enviar(orden);

        assertThat(posts()).isEqualTo(2);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(2);
        assertThat(repositorio.buscarIdExterno(idOrden.toString())).contains("ord-3");
        var cuerpos = alpaca.findAll(postRequestedFor(urlEqualTo(RUTA_POST))).stream()
                .map(r -> r.getBodyAsString()).toList();
        assertThat(cuerpos).hasSize(2);
        assertThat(cuerpos.get(0)).isEqualTo(cuerpos.get(1)).contains(idOrden.toString());
        assertThat(cuerpos.get(0)).contains("\"time_in_force\":\"day\"", "\"qty\":2");
    }

    @Test
    void reintentosAgotadosTerminanEnFallenSinDuplicarOrden() {
        config.setReenvioIncierto(true);
        alpaca.stubFor(post(urlEqualTo(RUTA_POST))
                .willReturn(aResponse().withStatus(503).withBody("{\"code\":\"upstream\",\"message\":\"503\"}")));
        getNoEncontrada();

        // Primer POST: dentro de la ventana de observación solo se verifica y se para.
        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);
        assertThat(posts()).isEqualTo(1);

        // Simula reinicio con la ventana ya expirada: el contador y la marca vienen de BD.
        reloj.avanzar(Duration.ofMinutes(10));
        reiniciarComponentes();
        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class)
                .satisfies(e -> assertThat(((BrokerOrdenesNoDisponibleException) e).getCodigo())
                        .isEqualTo(BrokerOrdenesNoDisponibleException.CODIGO))
                .hasMessageNotContaining(SECRETO);

        assertThat(posts()).isEqualTo(3);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(3);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(9);
        assertThat(repositorio.numeroOrdenes()).isEqualTo(1);
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "FALLIDO".equals(r.accion()));
    }

    @Test
    void reenvioIdempotenteNoCreaSegundaOrdenEfectiva() {
        postOk("ord-4", "accepted", "0");
        servicio.enviar(orden);

        getOk("ord-4", "accepted", "0");
        servicio.enviar(orden);

        assertThat(posts()).isEqualTo(1);
        assertThat(gets()).isGreaterThanOrEqualTo(1);
        assertThat(repositorio.numeroOrdenes()).isEqualTo(1);
        assertThat(repositorio.buscarIdExterno(idOrden.toString())).contains("ord-4");
        assertThat(eventos()).noneMatch(e -> e instanceof Eventos.OrdenEstadoCambiado
                && "rejected".equals(((Eventos.OrdenEstadoCambiado) e).estadoNuevo()));
    }

    @Test
    void consultaActualizaEstadoDePartiallyFilledAFilled() {
        postOk("ord-5", "accepted", "0");
        servicio.enviar(orden);

        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .withQueryParam("client_order_id", equalTo(idOrden.toString()))
                .inScenario("fills").whenScenarioStateIs(STARTED)
                .willReturn(okJson(orden("ord-5", "partially_filled", "1"))).willSetStateTo("dos"));
        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .withQueryParam("client_order_id", equalTo(idOrden.toString()))
                .inScenario("fills").whenScenarioStateIs("dos")
                .willReturn(okJson(orden("ord-5", "filled", "2"))));
        alpaca.stubFor(get(urlEqualTo("/v2/orders/ord-5/fills")).inScenario("fills2")
                .whenScenarioStateIs(STARTED)
                .willReturn(okJson("[" + fill("fill-a", "1", "190.10") + "]"))
                .willSetStateTo("dos"));
        alpaca.stubFor(get(urlEqualTo("/v2/orders/ord-5/fills")).inScenario("fills2")
                .whenScenarioStateIs("dos")
                .willReturn(okJson("[" + fill("fill-a", "1", "190.10") + ","
                        + fill("fill-b", "1", "190.20") + "]")));

        reconciliador.reconciliar();
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(4);
        assertThat(repositorio.fills(idOrden.toString())).hasSize(1);

        reconciliador.reconciliar();
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(11);
        assertThat(repositorio.fills(idOrden.toString()))
                .extracting(f -> f.idExterno()).containsExactly("fill-a", "fill-b");
        assertThat(repositorio.numeroTransacciones(idOrden.toString())).isEqualTo(1);
        assertThat(eventos()).filteredOn(e -> e instanceof Eventos.OrdenEjecutada).hasSize(1);
        assertThat(posts()).isEqualTo(1);
    }

    @Test
    void clientOrderIdDuplicado422SeAdoptaPorGet() {
        postRespuesta(422, "{\"code\":\"client_order_id_exists\",\"message\":\"ya existe\"}");
        getOk("ord-dup", "accepted", "0");
        // Adaptador nuevo (reinicio): no dispara el GET previo, pero el repositorio ya conoce la orden.
        reiniciarComponentes();

        OrdenBroker.Respuesta respuesta = servicio.enviar(orden);

        assertThat(respuesta.idExterno()).isEqualTo("ord-dup");
        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(2);
        assertThat(eventos()).noneMatch(e -> e instanceof Eventos.OrdenEstadoCambiado
                && "rejected".equals(((Eventos.OrdenEstadoCambiado) e).estadoNuevo()));
    }

    @Test
    void falloConsultaNuncaDevuelveOptionalEmpty() {
        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

        assertThatThrownBy(() -> adaptador.consultar(idOrden.toString()))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThat(posts()).isZero();
    }

    @Test
    void error401NoSeReintentaYNoRegistraCredenciales() {
        postRespuesta(401, "{\"code\":\"unauthorized\",\"message\":\"Bearer " + SECRETO + " rechazado\"}");

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class)
                .hasMessageNotContaining(SECRETO)
                .hasMessageNotContaining("APCA-API-");

        assertThat(posts()).isEqualTo(1);
        assertThat(auditoriaMemoria.registros()).noneMatch(r -> detalle(r).contains(SECRETO));
    }

    @Test
    void redaccionEliminaValorTrasApiKey() {
        String mensaje = "api key abc123xyz invalid; Authorization: Bearer abc123xyz";
        String redactado = RedactorSecretos.redactar(mensaje);

        assertThat(redactado).doesNotContain("abc123xyz").doesNotContain("Authorization").contains("[REDACTADO]");
        assertThat(RedactorSecretos.redactar("<ALPACA_API_SECRET>")).doesNotContain("ALPACA_API_SECRET");
    }

    @Test
    void cuerpoHttpValidoParaLosCuatroTipos() {
        for (OrdenBroker.Tipo tipo : OrdenBroker.Tipo.values()) {
            BigDecimal precio = tipo == OrdenBroker.Tipo.LIMIT ? new BigDecimal("190.10") : null;
            BigDecimal stop = tipo == OrdenBroker.Tipo.STOP_LOSS || tipo == OrdenBroker.Tipo.TAKE_PROFIT
                    ? new BigDecimal("188.00") : null;
            OrdenBroker.Solicitud sol = new OrdenBroker.Solicitud(idOrden.toString(), "aapl",
                    OrdenBroker.Lado.VENTA, 2, tipo, precio, stop);
            String cuerpo = adaptador.cuerpo(sol);

            assertThat(cuerpo).contains("\"client_order_id\":\"" + idOrden + "\"")
                    .contains("\"symbol\":\"AAPL\"").contains("\"qty\":2").contains("\"side\":\"sell\"")
                    .contains("\"time_in_force\":\"day\"")
                    .contains("\"type\":\"" + switch (tipo) {
                        case MARKET -> "market";
                        case LIMIT, TAKE_PROFIT -> "limit"; // Alpaca no tiene tipo take_profit
                        case STOP_LOSS -> "stop";
                    } + "\"");
            assertThat(cuerpo.contains("limit_price")).isEqualTo(
                    tipo == OrdenBroker.Tipo.LIMIT || tipo == OrdenBroker.Tipo.TAKE_PROFIT);
            assertThat(cuerpo.contains("stop_price")).isEqualTo(tipo == OrdenBroker.Tipo.STOP_LOSS);
            assertThat(adaptador.cuerpo(sol)).isEqualTo(cuerpo);
        }
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withBody(
                orden("ord-6", "accepted", "0"))));
        servicio.enviar(orden);
        alpaca.verify(postRequestedFor(urlEqualTo(RUTA_POST))
                .withRequestBody(matchingJsonPath("$.time_in_force", equalTo("day")))
                .withRequestBody(matchingJsonPath("$.qty", matching("2"))));
    }

    @Test
    void cancelacionSinReenvioCiego() {
        postOk("ord-7", "accepted", "0");
        servicio.enviar(orden);
        alpaca.stubFor(delete(urlEqualTo("/v2/orders/ord-7"))
                .willReturn(aResponse().withStatus(503).withBody("{\"message\":\"no disponible\"}")));

        assertThatThrownBy(() -> adaptador.cancelar(idOrden.toString()))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(2);
    }

    @Test
    void respuestaTardiaNoDegradaFilled() {
        postOk("ord-8", "accepted", "0");
        servicio.enviar(orden);

        sincronizador.aplicar(idOrden.toString(),
                new OrdenBroker.Respuesta("ord-8", idOrden.toString(), OrdenBroker.Estado.EJECUTADA,
                        2, new BigDecimal("190.10"), null), EstadoExterno.FILLED, List.of());
        sincronizador.aplicar(idOrden.toString(),
                new OrdenBroker.Respuesta("ord-8", idOrden.toString(), OrdenBroker.Estado.ACEPTADA,
                        0, null, null), EstadoExterno.ACCEPTED, List.of());

        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(11);
        assertThat(repositorio.estadoExterno(idOrden.toString())).isEqualTo(EstadoExterno.FILLED);
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "SINCRONIZACION_OMITIDA".equals(r.accion()));
    }

    @Test
    void estadoNewNoEscribeEnviadaAMercado() {
        postOk("ord-9", "new", "0");

        servicio.enviar(orden);

        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(1);
        assertThat(repositorio.estadoExterno(idOrden.toString())).isEqualTo(EstadoExterno.NEW);
        assertThat(repositorio.enviadaAMercadoEn(idOrden.toString())).isNull();
        assertThat(repositorio.buscarIdExterno(idOrden.toString())).contains("ord-9");
    }

    @Test
    void fallaEndpointFillsDejaEnRevisionSinFill() {
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withBody(
                orden("ord-10", "filled", "2"))));
        alpaca.stubFor(get(urlEqualTo("/v2/orders/ord-10/fills"))
                .willReturn(aResponse().withStatus(503).withBody("{\"message\":\"no disponible\"}")));

        servicio.enviar(orden);

        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(8);
        assertThat(repositorio.fills(idOrden.toString())).isEmpty();
        assertThat(eventos()).noneMatch(e -> e instanceof Eventos.OrdenEjecutada);
    }

    @Test
    void eventoEjecutadaIdDeterministaTrasReinicio() {
        postOk("ord-11", "accepted", "0");
        servicio.enviar(orden);
        List<co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal> fills =
                List.of(new co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal(
                        "fill-11", 2, new BigDecimal("190.10"), Instant.parse("2026-01-01T00:00:00Z")));

        sincronizador.aplicar(idOrden.toString(),
                new OrdenBroker.Respuesta("ord-11", idOrden.toString(), OrdenBroker.Estado.EJECUTADA,
                        2, new BigDecimal("190.10"), null), EstadoExterno.FILLED, fills);
        reiniciarComponentes();
        sincronizador.aplicar(idOrden.toString(),
                new OrdenBroker.Respuesta("ord-11", idOrden.toString(), OrdenBroker.Estado.EJECUTADA,
                        2, new BigDecimal("190.10"), null), EstadoExterno.FILLED, fills);

        List<EventoDominio> ejecutadas = eventos().stream()
                .filter(e -> e instanceof Eventos.OrdenEjecutada).toList();
        assertThat(ejecutadas).hasSize(1);
        assertThat(ejecutadas.get(0).metadatos().id())
                .isEqualTo(SincronizadorOrdenesService.idDeterminista("alpaca-ejecucion:fill-11"));
    }

    @Test
    void dosHilosConcurrentesSoloUnPostEnVuelo() throws Exception {
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withFixedDelay(300)
                .withBody(orden("ord-12", "accepted", "0"))));
        getOk("ord-12", "accepted", "0");
        // La orden ya existe: el lock que se prueba es el del POST (single-flight), no el del
        // INSERT local, que no es atómico entre hilos en el adaptador en memoria.
        repositorio.insertar(orden);
        CountDownLatch salida = new CountDownLatch(2);
        AtomicInteger fallos = new AtomicInteger();

        Thread a = new Thread(() -> {
            try { servicio.enviar(orden); } catch (RuntimeException e) { fallos.incrementAndGet(); }
            finally { salida.countDown(); }
        });
        Thread b = new Thread(() -> {
            try { servicio.enviar(orden); } catch (RuntimeException e) { fallos.incrementAndGet(); }
            finally { salida.countDown(); }
        });
        a.start();
        b.start();
        assertThat(salida.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(fallos.get()).isZero();
        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.numeroOrdenes()).isEqualTo(1);
        assertThat(repositorio.buscarIdExterno(idOrden.toString())).contains("ord-12");
    }

    @Test
    void reconciliadorSinRequestGeneraTraceId() {
        postOk("ord-13", "accepted", "0");
        servicio.enviar(orden);
        getOk("ord-13", "partially_filled", "1");
        alpaca.stubFor(get(urlEqualTo("/v2/orders/ord-13/fills"))
                .willReturn(okJson("[" + fill("fill-13", "1", "190.10") + "]")));

        reconciliador.reconciliar();

        assertThat(trazasWorker).containsExactly("reconcile-" + idOrden);
        assertThat(repositorio.traceId(idOrden.toString())).isEqualTo("reconcile-" + idOrden);
        assertThat(posts()).isEqualTo(1);
    }

    @Test
    void retryAfterFechaFueraDelTechoNoReintenta() {
        String fecha = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                reloj.instant().plus(Duration.ofSeconds(30)).atZone(ZoneOffset.UTC));
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withStatus(429)
                .withHeader("Retry-After", fecha).withBody("{\"code\":\"rate_limit\"}")));

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);

        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(8);
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "RATE_LIMIT_DIFERIDO".equals(r.accion()));
    }

    @Test
    void fallaPersistenciaAntesDelEnvioYNoHayLlamadaHttp() {
        EnviarOrdenAlpacaService serviceQueFalla = new EnviarOrdenAlpacaService(
                new co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort() {
                    @Override
                    public <T> T enTransaccion(java.util.function.Supplier<T> trabajo) {
                        throw new IllegalStateException("BD caída en T1");
                    }
                }, repositorio, adaptador, adaptador::consultarFills, adaptador::ultimoEstado,
                sincronizador, eventos::add, registrador(), () -> "trace-prueba", reloj);

        assertThatThrownBy(() -> serviceQueFalla.enviar(orden))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("T1");

        assertThat(alpaca.getAllServeEvents()).isEmpty();
        assertThat(auditoriaMemoria.registros()).isEmpty();
        assertThat(eventos()).isEmpty();
    }

    @Test
    void estadoDesconocidoNoInventaInformacionYQuedaEnRevision() {
        postRespuesta(200, "{\"client_order_id\":\"" + idOrden
                + "\",\"status\":\"future_state_xyz\",\"filled_qty\":\"0\"}");

        servicio.enviar(orden);

        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(8);
        assertThat(repositorio.estadoExterno(idOrden.toString())).isEqualTo(EstadoExterno.UNKNOWN);
        assertThat(repositorio.buscarIdExterno(idOrden.toString())).isEmpty();
        assertThat(repositorio.fills(idOrden.toString())).isEmpty();
        assertThat(eventos()).noneMatch(e -> e instanceof Eventos.OrdenEjecutada);
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "ORDEN_ESTADO_SINCRONIZADO".equals(r.accion())
                && "unknown".equals(r.detalle().get("estadoExterno")));
    }

    @Test
    void erroresDelProveedorNoExponenSecretosEnAuditoriaNiRespuesta() {
        String marcador = "<ALPACA_API_SECRET>";
        String mensaje = "api key " + marcador + " invalid; Authorization: Bearer " + marcador;
        postRespuesta(422, "{\"code\":\"invalid_limit_price\",\"message\":\"" + mensaje + "\"}");

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(OrdenAlpacaRechazadaException.class)
                .hasMessageNotContaining(marcador)
                .hasMessageNotContaining("Authorization");

        assertThat(posts()).isEqualTo(1);
        assertThat(gets()).isZero();
        assertThat(repositorio.motivo(idOrden.toString()))
                .doesNotContain(marcador)
                .doesNotContain("Authorization");
        assertThat(auditoriaMemoria.registros()).noneMatch(r -> detalle(r).contains(marcador)
                || detalle(r).contains("Authorization"));
    }

    @Test
    void falloHttpDeAlpacaOrdersEmiteEventoConProveedorYOperacionSinCuerpoNiCredenciales() {
        String canary = "alpaca-orders-provider-canary";
        postRespuesta(503, "{\"message\":\"" + canary + "\"}");
        Logger eventLogger = (Logger) LoggerFactory.getLogger("observability.events");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        eventLogger.addAppender(appender);
        String traceId = UUID.randomUUID().toString();
        MDC.put("traceId", traceId);
        try {
            assertThatThrownBy(() -> servicio.enviar(orden))
                    .isInstanceOf(BrokerOrdenesNoDisponibleException.class)
                    .hasMessageNotContaining(canary).hasMessageNotContaining(CLAVE).hasMessageNotContaining(SECRETO);
            ILoggingEvent event = appender.list.stream()
                    .filter(log -> "provider.request.failed".equals(log.getMDCPropertyMap().get("event")))
                    .findFirst().orElseThrow();
            assertThat(event.getMDCPropertyMap()).containsEntry("provider", "alpaca_orders")
                    .containsEntry("operation", "orders.http").containsEntry("outcome", "http_503")
                    .containsEntry("traceId", traceId);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(canary, CLAVE, SECRETO);
            assertThat(event.getMDCPropertyMap().toString()).doesNotContain(canary, CLAVE, SECRETO);
        } finally {
            MDC.clear();
            eventLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void baseUrlConUserInfoFallaArranqueSinImprimirUrl() {
        AlpacaOrdenesProperties mala = new AlpacaOrdenesProperties();
        mala.setBaseUrl("https://usr:pwd@api.example.com");

        assertThatThrownBy(mala::validar)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("configuración base")
                .hasMessageNotContaining("usr")
                .hasMessageNotContaining("pwd")
                .hasMessageNotContaining("api.example.com")
                .hasMessageNotContaining("https://");
        assertThat(mala.toString()).doesNotContain("usr").doesNotContain("api.example.com");
    }

    @Test
    void fillsRealesConIdDeAlpacaNoInventado() {
        postOk("ord-fills", "filled", "2");
        alpaca.stubFor(get(urlEqualTo("/v2/orders/ord-fills/fills"))
                .willReturn(okJson("[" + fill("fill-a", "1", "190.10") + ","
                        + fill("fill-b", "1", "190.20") + "]")));

        servicio.enviar(orden);

        assertThat(repositorio.fills(idOrden.toString())).extracting(f -> f.idExterno())
                .containsExactly("fill-a", "fill-b");
        assertThat(repositorio.numeroTransacciones(idOrden.toString())).isEqualTo(1);
        assertThat(eventos()).filteredOn(e -> e instanceof Eventos.OrdenEjecutada)
                .extracting(e -> e.metadatos().id())
                .containsExactly(SincronizadorOrdenesService.idDeterminista("alpaca-ejecucion:fill-b"));
    }

    @Test
    void transaccionUnicaParaFillsParcialesRepetidos() {
        postOk("ord-unica", "accepted", "0");
        servicio.enviar(orden);
        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .withQueryParam("client_order_id", equalTo(idOrden.toString()))
                .willReturn(okJson(orden("ord-unica", "filled", "2"))));
        alpaca.stubFor(get(urlEqualTo("/v2/orders/ord-unica/fills"))
                .willReturn(okJson("[" + fill("fill-a", "1", "190.10") + ","
                        + fill("fill-b", "1", "190.20") + "]")));

        reconciliador.reconciliar();
        reconciliador.reconciliar();

        assertThat(repositorio.fills(idOrden.toString())).hasSize(2);
        assertThat(repositorio.numeroTransacciones(idOrden.toString())).isEqualTo(1);
        assertThat(eventos()).filteredOn(e -> e instanceof Eventos.OrdenEjecutada).hasSize(1);
        assertThat(posts()).isEqualTo(1);
    }

    @Test
    void contadorIntentosPersistidoSobreviveReinicio() {
        config.setReenvioIncierto(true);
        config.setMaximoIntentos(2);
        alpaca.stubFor(post(urlEqualTo(RUTA_POST))
                .willReturn(aResponse().withStatus(503).withBody("{\"code\":\"upstream\",\"message\":\"503\"}")));
        getNoEncontrada();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(1);

        reloj.avanzar(Duration.ofMinutes(6));
        reiniciarComponentes();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThat(posts()).isEqualTo(2);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(2);
        assertThat(repositorio.primerIntentoEn(idOrden.toString())).isNotNull();
    }

    @Test
    void presupuestoDeReintentosEsConfigurableMasAllaDeTres() {
        AlpacaOrdenesProperties configuracionProduccion = new AlpacaOrdenesProperties();
        configuracionProduccion.setBaseUrl("https://api.alpaca.markets");
        configuracionProduccion.setMaximoIntentos(4);
        configuracionProduccion.validar();
        assertThat(configuracionProduccion.getMaximoIntentos()).isEqualTo(4);

        config.setReenvioIncierto(true);
        config.setMaximoIntentos(4);
        alpaca.stubFor(post(urlEqualTo(RUTA_POST))
                .willReturn(aResponse().withStatus(503).withBody("{\"code\":\"upstream\",\"message\":\"503\"}")));
        getNoEncontrada();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);
        // Con la ventana expirada, el reenvío agota los intentos restantes en un solo ciclo.
        reloj.avanzar(Duration.ofMinutes(6));
        reiniciarComponentes();
        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThat(posts()).isEqualTo(4);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(4);
    }

    @Test
    void cancelacion204DevuelveEstadoRealSinReenviar() {
        postOk("ord-cancel", "accepted", "0");
        servicio.enviar(orden);
        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .withQueryParam("client_order_id", equalTo(idOrden.toString()))
                .inScenario("cancelar").whenScenarioStateIs(STARTED)
                .willReturn(okJson(orden("ord-cancel", "accepted", "0"))).willSetStateTo("cancelada"));
        alpaca.stubFor(get(urlPathEqualTo(RUTA_GET))
                .withQueryParam("client_order_id", equalTo(idOrden.toString()))
                .inScenario("cancelar").whenScenarioStateIs("cancelada")
                .willReturn(okJson(orden("ord-cancel", "canceled", "0"))));
        alpaca.stubFor(delete(urlEqualTo("/v2/orders/ord-cancel")).willReturn(aResponse().withStatus(204)));

        OrdenBroker.Respuesta respuesta = adaptador.cancelar(idOrden.toString());

        assertThat(respuesta.estado()).isEqualTo(OrdenBroker.Estado.CANCELADA);
        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(2);
    }

    @Test
    void cancelacion401NoReintentaNiMuestraCredenciales() {
        postOk("ord-cancel401", "accepted", "0");
        servicio.enviar(orden);
        alpaca.stubFor(delete(urlEqualTo("/v2/orders/ord-cancel401"))
                .willReturn(aResponse().withStatus(401)
                        .withBody("{\"message\":\"Bearer " + SECRETO + " rechazado\"}")));
        getOk("ord-cancel401", "accepted", "0");

        assertThatThrownBy(() -> adaptador.cancelar(idOrden.toString()))
                .isInstanceOf(BrokerOrdenesNoDisponibleException.class)
                .hasMessageNotContaining(SECRETO);
        assertThat(posts()).isEqualTo(1);
    }

    @Test
    void configuracionAlpacaRegistraElPuertoSinCambiarContrato() {
        ApplicationContextRunner base = new ApplicationContextRunner()
                .withUserConfiguration(CompartidoBeansConfig.class, AlpacaOrdenesBeansConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new);

        base.withPropertyValues("accionesud.integraciones.broker=alpaca",
                "accionesud.integraciones.alpaca-ordenes.api-key=" + CLAVE,
                "accionesud.integraciones.alpaca-ordenes.api-secret=" + SECRETO)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(BrokerOrdenesPort.class)).isInstanceOf(AlpacaOrdenesAdapter.class);
                    assertThat(ctx.getBean(EnviarOrdenAlpacaUseCase.class))
                            .isInstanceOf(EnviarOrdenAlpacaService.class);
                });

        base.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(BrokerOrdenesPort.class))
                    .isInstanceOf(BrokerOrdenesSimuladoAdapter.class);
        });
    }

    @Test
    void conflictoIdExternoDejaEnRevisionYAvisaSinPublicar() {
        postOk("ord-conflicto", "accepted", "0");
        servicio.enviar(orden);

        OrdenLocal otra = new OrdenLocal(UUID.randomUUID(), UUID.randomUUID(), 1, UUID.randomUUID(),
                "MSFT", OrdenBroker.Lado.COMPRA, 1, OrdenBroker.Tipo.MARKET, null, null, "trace-otra");
        repositorio.insertar(otra);
        sincronizador.aplicar(otra.clientOrderId(),
                new OrdenBroker.Respuesta("ord-conflicto", otra.clientOrderId(),
                        OrdenBroker.Estado.ACEPTADA, 0, null, null), EstadoExterno.ACCEPTED, List.of());

        assertThat(repositorio.buscarIdExterno(otra.clientOrderId())).isEmpty();
        assertThat(repositorio.estadoInterno(otra.clientOrderId())).isEqualTo(8);
        assertThat(repositorio.estadoExterno(otra.clientOrderId())).isEqualTo(EstadoExterno.UNKNOWN);
        assertThat(auditoriaMemoria.registros()).anyMatch(r -> "ID_EXTERNO_EN_CONFLICTO".equals(r.accion()));
        assertThat(eventos()).noneMatch(e -> e instanceof Eventos.OrdenEstadoCambiado
                && ((Eventos.OrdenEstadoCambiado) e).ordenId().equals(otra.id()));
    }

    @Test
    void segundoEnvioConInciertoSinFlagNoHaceSegundoPost() {
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
        getNoEncontrada();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);
        assertThat(posts()).isEqualTo(1);

        // Reinicio: el adaptador olvida la orden, pero el contador persistido impide el segundo POST.
        reiniciarComponentes();
        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);

        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.intentos(idOrden.toString())).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(8);
    }

    @Test
    void ventanaObservacionUsaPrimerIntentoPersistido() {
        config.setReenvioIncierto(true);
        alpaca.stubFor(post(urlEqualTo(RUTA_POST)).willReturn(aResponse().withStatus(503)
                .withBody("{\"code\":\"upstream\"}")));
        getNoEncontrada();

        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);
        assertThat(repositorio.primerIntentoEn(idOrden.toString()))
                .contains(Instant.parse("2026-01-01T00:00:00Z"));

        // Sin avanzar el reloj la ventana sigue abierta aunque el adaptador se reinicie.
        reiniciarComponentes();
        assertThatThrownBy(() -> servicio.enviar(orden))
                .isInstanceOf(BrokerOrdenesIncertidumbreException.class);

        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.primerIntentoEn(idOrden.toString()))
                .contains(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void cancelacion404DevuelveCanceladaSinReenviar() {
        postOk("ord-cancel404", "accepted", "0");
        servicio.enviar(orden);
        getOk("ord-cancel404", "accepted", "0");
        alpaca.stubFor(delete(urlEqualTo("/v2/orders/ord-cancel404"))
                .willReturn(aResponse().withStatus(404).withBody("{\"code\":\"not_found\"}")));

        OrdenBroker.Respuesta respuesta = adaptador.cancelar(idOrden.toString());

        assertThat(respuesta.estado()).isEqualTo(OrdenBroker.Estado.CANCELADA);
        assertThat(respuesta.idExterno()).isEqualTo("ord-cancel404");
        assertThat(posts()).isEqualTo(1);
        assertThat(repositorio.estadoInterno(idOrden.toString())).isEqualTo(2);
    }

    // ------------------------------------------------------------------ helpers

    private List<EventoDominio> eventos() {
        return eventos;
    }

    private static String detalle(co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria r) {
        return String.join("|", r.detalle().values());
    }

    /** Reloj falso y mutable para simular la ventana de observación sin dormir. */
    private static final class RelojMutable extends Clock {
        private Instant ahora;
        private final ZoneId zona = ZoneOffset.UTC;

        private RelojMutable(Instant ahora) {
            this.ahora = ahora;
        }

        private void avanzar(Duration duracion) {
            ahora = ahora.plus(duracion);
        }

        @Override public ZoneId getZone() { return zona; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return ahora; }
    }
}
