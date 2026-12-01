package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.pagos;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.out.pagos.StripePasarelaAdapter.Reintentos;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.EstadoSesion;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.SesionCheckout;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.SolicitudCheckout;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** API de Stripe simulada con WireMock: sin credenciales reales. */
class StripeSuscripcionesAdapterTest {

    private static final String SESIONES = "/v1/checkout/sessions";
    static final WireMockServer stripe = new WireMockServer(options().dynamicPort());

    private final List<Duration> esperas = new ArrayList<>();
    private StripeSuscripcionesAdapter pasarela;
    private UUID suscripcion;

    @BeforeAll
    static void iniciar() {
        stripe.start();
    }

    @AfterAll
    static void detener() {
        stripe.stop();
    }

    @BeforeEach
    void preparar() {
        stripe.resetAll();
        esperas.clear();
        suscripcion = UUID.randomUUID();
        pasarela = new StripeSuscripcionesAdapter(HttpClient.newHttpClient(), new ObjectMapper(), stripe.baseUrl(),
                "sk_test_prueba", "http://localhost:5173/premium?pago=exito", "http://localhost:5173/premium",
                Duration.ofSeconds(5), new Reintentos(2, Duration.ofMillis(100)), esperas::add);
    }

    private SesionCheckout crear() {
        return pasarela.crearSesion(new SolicitudCheckout(suscripcion, UUID.randomUUID(), "Suscripción mensual",
                "month", new BigDecimal("12.00"), "USD"));
    }

    private static String sesion(String estado) {
        return """
                {"id":"cs_test_1","object":"checkout.session","status":"%s",
                 "url":"https://checkout.stripe.com/c/pay/cs_test_1","expires_at":1795800000}""".formatted(estado);
    }

    @Test
    void creaUnaSesionDeSuscripcionConPrecioRecurrenteYClaveDeIdempotencia() {
        stripe.stubFor(post(urlEqualTo(SESIONES)).willReturn(okJson(sesion("open"))));

        SesionCheckout s = crear();

        assertThat(s.estado()).isEqualTo(EstadoSesion.ABIERTA);
        assertThat(s.url()).isEqualTo("https://checkout.stripe.com/c/pay/cs_test_1");
        stripe.verify(postRequestedFor(urlEqualTo(SESIONES))
                .withHeader("Authorization", equalTo("Bearer sk_test_prueba"))
                .withHeader("Idempotency-Key", equalTo("suscripcion-" + suscripcion))
                .withRequestBody(containing("mode=subscription"))
                .withRequestBody(containing("line_items%5B0%5D%5Bprice_data%5D%5Bunit_amount%5D=1200"))
                .withRequestBody(containing("line_items%5B0%5D%5Bprice_data%5D%5Brecurring%5D%5Binterval%5D=month"))
                .withRequestBody(containing("subscription_data%5Bmetadata%5D%5BsuscripcionId%5D=" + suscripcion))
                .withRequestBody(containing("client_reference_id=" + suscripcion)));
    }

    @Test
    void reintentaUn429ConLaMismaClaveYEsperaExponencial() {
        stripe.stubFor(post(urlEqualTo(SESIONES)).inScenario("429").whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(429).withBody("{\"error\":{\"type\":\"rate_limit_error\"}}"))
                .willSetStateTo("segundo"));
        stripe.stubFor(post(urlEqualTo(SESIONES)).inScenario("429").whenScenarioStateIs("segundo")
                .willReturn(okJson(sesion("open"))));

        assertThat(crear().id()).isEqualTo("cs_test_1");
        assertThat(esperas).containsExactly(Duration.ofMillis(100));
    }

    @Test
    void noReintentaUnErrorDeLaSolicitudNiUnIdempotencyError() {
        stripe.stubFor(post(urlEqualTo(SESIONES)).willReturn(aResponse().withStatus(400)
                .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"param\":\"line_items\"}}")));
        assertThatThrownBy(this::crear).isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);

        stripe.resetAll();
        stripe.stubFor(post(urlEqualTo(SESIONES)).willReturn(aResponse().withStatus(409)
                .withBody("{\"error\":{\"type\":\"idempotency_error\"}}")));
        assertThatThrownBy(this::crear).isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);
        assertThat(esperas).isEmpty();
    }

    @Test
    void consultaElEstadoDeLaSesion() {
        stripe.stubFor(get(urlEqualTo(SESIONES + "/cs_test_1")).willReturn(okJson(sesion("complete"))));

        assertThat(pasarela.consultarSesion("cs_test_1")).get().satisfies(s -> {
            assertThat(s.estado()).isEqualTo(EstadoSesion.COMPLETADA);
            assertThat(s.url()).isNull();
        });
        stripe.stubFor(get(urlEqualTo(SESIONES + "/cs_inexistente")).willReturn(aResponse().withStatus(404)
                .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}")));
        assertThat(pasarela.consultarSesion("cs_inexistente")).isEmpty();
    }

    @Test
    void unErrorTransitorioAlConsultarLaSesionSePropagaEnVezDeTomarseComoVencida() {
        for (int status : new int[] {500, 503, 401}) {
            stripe.resetAll();
            stripe.stubFor(get(urlEqualTo(SESIONES + "/cs_test_1")).willReturn(aResponse().withStatus(status)
                    .withBody("{\"error\":{\"type\":\"api_error\"}}")));

            assertThatThrownBy(() -> pasarela.consultarSesion("cs_test_1"))
                    .as("status %d", status)
                    .isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);
        }
        // Un 404 que no es resource_missing tampoco se toma como "no existe".
        stripe.resetAll();
        stripe.stubFor(get(urlEqualTo(SESIONES + "/cs_test_1")).willReturn(aResponse().withStatus(404)));
        assertThatThrownBy(() -> pasarela.consultarSesion("cs_test_1"))
                .isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);
    }

    @Test
    void cancelaLaSuscripcionYToleraQueYaNoExista() {
        stripe.stubFor(delete(urlEqualTo("/v1/subscriptions/sub_1")).willReturn(okJson(
                "{\"id\":\"sub_1\",\"object\":\"subscription\",\"status\":\"canceled\"}")));
        stripe.stubFor(delete(urlEqualTo("/v1/subscriptions/sub_viejo")).willReturn(aResponse().withStatus(404)
                .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}")));

        pasarela.cancelarSuscripcion("sub_1");
        assertThatCode(() -> pasarela.cancelarSuscripcion("sub_viejo")).doesNotThrowAnyException();

        stripe.verify(deleteRequestedFor(urlEqualTo("/v1/subscriptions/sub_1"))
                .withHeader("Authorization", equalTo("Bearer sk_test_prueba")));
    }

    @Test
    void unErrorDelServidorAlCancelarSeInforma() {
        stripe.stubFor(delete(urlEqualTo("/v1/subscriptions/sub_1")).willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> pasarela.cancelarSuscripcion("sub_1"))
                .isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);
    }

    @Test
    void falloHttpDeStripeSuscripcionesEmiteEventoSinMensajeNiCausaExterna() {
        String canary = "stripe-subscription-provider-canary";
        stripe.stubFor(post(urlEqualTo(SESIONES)).willReturn(aResponse().withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"type\":\"api_error\",\"message\":\"" + canary + "\"}}")));
        Logger eventLogger = (Logger) LoggerFactory.getLogger("observability.events");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        eventLogger.addAppender(appender);
        String traceId = UUID.randomUUID().toString();
        MDC.put("traceId", traceId);
        try {
            assertThatThrownBy(this::crear).isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class)
                    .hasNoCause().hasMessageNotContaining(canary).hasMessageNotContaining("sk_test_prueba");
            ILoggingEvent event = appender.list.stream()
                    .filter(log -> "provider.request.failed".equals(log.getMDCPropertyMap().get("event")))
                    .findFirst().orElseThrow();
            assertThat(event.getMDCPropertyMap()).containsEntry("provider", "stripe_subscriptions")
                    .containsEntry("operation", "checkout.create").containsEntry("outcome", "http_500")
                    .containsEntry("traceId", traceId);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(canary, "sk_test_prueba");
            assertThat(event.getMDCPropertyMap().toString()).doesNotContain(canary, "sk_test_prueba");
        } finally {
            MDC.clear();
            eventLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void cerrarUnaSesionNoFallaAunqueStripeResponda() {
        stripe.stubFor(post(urlEqualTo(SESIONES + "/cs_test_1/expire")).willReturn(aResponse().withStatus(400)));

        assertThatCode(() -> pasarela.expirarSesion("cs_test_1")).doesNotThrowAnyException();
    }
}
