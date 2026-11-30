package co.edu.udistrital.accionesud.suscripciones.infrastructure;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.shared.application.port.out.AccesoPremiumPort;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook.FirmaWebhookSuscripciones;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.persistence.AccesoPremiumJdbcAdapter;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * SCRUM-54 de punta a punta sobre Postgres: Stripe lo simula WireMock (sin credenciales reales) y
 * los avisos llegan firmados al webhook.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SuscripcionesPostgresIntegrationTest extends PostgresSpringSupport {

    static final WireMockServer stripe = new WireMockServer(options().dynamicPort());

    static {
        stripe.start();
    }

    @AfterAll
    static void detener() {
        stripe.stop();
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.integraciones.pagos", () -> "stripe");
        registry.add("accionesud.pagos.stripe.base-url", stripe::baseUrl);
        registry.add("accionesud.pagos.stripe.secret-key", () -> "sk_test_prueba");
        registry.add("accionesud.pagos.stripe.webhook-secret", () -> "whsec_recargas");
        registry.add("accionesud.suscripciones.webhook-secret", () -> "whsec_suscripciones");
    }

    @Autowired MockMvc mvc;
    @Autowired AccesoPremiumPort premium;
    @Autowired FirmaWebhookSuscripciones firma;

    private UUID laura;

    @BeforeEach
    void preparar() {
        stripe.resetAll();
        laura = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Laura', 'Prueba', ?, 'hash')""", laura, "laura-" + laura + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id) VALUES (?, 1)", laura);
        stripe.stubFor(WireMock.post(urlEqualTo("/v1/checkout/sessions")).willReturn(okJson("""
                {"id":"cs_test_%s","object":"checkout.session","status":"open",
                 "url":"https://checkout.stripe.com/c/pay/cs_test","expires_at":1795800000}""".formatted(laura))));
    }

    private static RequestPostProcessor inversionista(UUID id) {
        return user(id.toString()).roles("INVERSIONISTA");
    }

    private String pagar(String plan) throws Exception {
        String cuerpo = mvc.perform(post("/api/v1/suscripciones/checkout").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planId\":\"" + plan + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.suscripcion.estado").value("PENDIENTE"))
                .andExpect(jsonPath("$.urlPago").value("https://checkout.stripe.com/c/pay/cs_test"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(cuerpo, "$.suscripcion.id");
    }

    private ResultActions aviso(String json) throws Exception {
        byte[] cuerpo = json.getBytes(StandardCharsets.UTF_8);
        return mvc.perform(post("/api/v1/suscripciones/stripe/webhook")
                .contentType("application/json; charset=utf-8").content(cuerpo)
                .header("Stripe-Signature", firma.verificador().encabezado(Instant.now().getEpochSecond(), cuerpo)));
    }

    private static String checkoutPagado(String eventoId, String suscripcion) {
        return """
                {"id":"%s","object":"event","type":"checkout.session.completed","data":{"object":{
                "id":"cs_test_1","object":"checkout.session","mode":"subscription","payment_status":"paid",
                "subscription":"sub_%s","invoice":"in_1_%s","amount_total":1200,"currency":"usd",
                "client_reference_id":"%s","metadata":{"suscripcionId":"%s"}}}}"""
                .formatted(eventoId, suscripcion, suscripcion, suscripcion, suscripcion);
    }

    private int pagos(String suscripcion) {
        return jdbc.queryForObject("SELECT count(*) FROM pago_suscripcion WHERE suscripcion_id = ?::uuid",
                Integer.class, suscripcion);
    }

    private List<String> auditoria(String suscripcion) {
        return jdbc.queryForList("""
                SELECT accion FROM auditoria_evento WHERE entidad = 'SUSCRIPCION' AND entidad_id = ? ORDER BY id""",
                String.class, suscripcion);
    }

    @Test
    void lasFuncionesPremiumConsultanLaTablaDeSuscripciones() {
        assertThat(premium).isInstanceOf(AccesoPremiumJdbcAdapter.class);
    }

    @Test
    void listaLosPlanesYSinSuscripcionEsBasica() throws Exception {
        mvc.perform(get("/api/v1/suscripciones/planes").with(inversionista(laura)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("MENSUAL"))
                .andExpect(jsonPath("$[0].precio").value("12.00"))
                .andExpect(jsonPath("$[1].id").value("ANUAL"));
        mvc.perform(get("/api/v1/suscripciones/actual").with(inversionista(laura)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("BASICA"));
    }

    @Test
    void pagarActivarRenovarYTerminarConAvisosFirmados() throws Exception {
        String id = pagar("MENSUAL");
        stripe.verify(postRequestedFor(urlEqualTo("/v1/checkout/sessions"))
                .withHeader("Idempotency-Key", WireMock.equalTo("suscripcion-" + id))
                .withRequestBody(containing("mode=subscription")));
        assertThat(premium.esPremium(laura)).isFalse();

        aviso(checkoutPagado("evt_a_" + id, id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.resultado").value("PROCESADO"));
        aviso(checkoutPagado("evt_a_" + id, id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.resultado").value("REPETIDO"));

        assertThat(premium.esPremium(laura)).isTrue();
        assertThat(pagos(id)).isEqualTo(1);
        mvc.perform(get("/api/v1/suscripciones/actual").with(inversionista(laura)))
                .andExpect(jsonPath("$.estado").value("ACTIVA"))
                .andExpect(jsonPath("$.planId").value("MENSUAL"));

        aviso("""
                {"id":"evt_b_%s","object":"event","type":"invoice.paid","data":{"object":{"id":"in_2_%s",
                "object":"invoice","amount_paid":1200,"currency":"usd",
                "parent":{"subscription_details":{"subscription":"sub_%s","metadata":{}}},
                "lines":{"data":[{"period":{"end":1897600000}}]}}}}""".formatted(id, id, id))
                .andExpect(jsonPath("$.resultado").value("PROCESADO"));
        assertThat(pagos(id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT termina_en FROM suscripcion WHERE id = ?::uuid", java.sql.Timestamp.class,
                id).toInstant()).isEqualTo(Instant.ofEpochSecond(1897600000));

        aviso("""
                {"id":"evt_c_%s","object":"event","type":"customer.subscription.deleted","data":{"object":{
                "id":"sub_%s","object":"subscription","status":"canceled"}}}""".formatted(id, id))
                .andExpect(jsonPath("$.resultado").value("PROCESADO"));
        assertThat(premium.esPremium(laura)).isFalse();
        assertThat(auditoria(id)).containsExactly("SUSCRIPCION_PAGO_INICIADO", "SUSCRIPCION_PAGO_APROBADO",
                "SUSCRIPCION_ACTIVA", "SUSCRIPCION_PAGO_APROBADO", "SUSCRIPCION_CANCELADA");
    }

    @Test
    void elInversionistaCancelaYSeCancelaEnStripe() throws Exception {
        String id = pagar("ANUAL");
        aviso(checkoutPagado("evt_d_" + id, id)).andExpect(status().isOk());
        stripe.stubFor(WireMock.delete(urlEqualTo("/v1/subscriptions/sub_" + id)).willReturn(okJson(
                "{\"id\":\"sub_" + id + "\",\"object\":\"subscription\",\"status\":\"canceled\"}")));

        mvc.perform(delete("/api/v1/suscripciones/actual").with(inversionista(laura)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("CANCELADA"))
                .andExpect(jsonPath("$.terminaEn").exists());

        stripe.verify(deleteRequestedFor(urlEqualTo("/v1/subscriptions/sub_" + id)));
        assertThat(premium.esPremium(laura)).isFalse();
        // El aviso que Stripe manda después no cambia nada.
        aviso("""
                {"id":"evt_e_%s","object":"event","type":"customer.subscription.deleted","data":{"object":{
                "id":"sub_%s","object":"subscription","status":"canceled"}}}""".formatted(id, id))
                .andExpect(jsonPath("$.resultado").value("PROCESADO"));
        assertThat(auditoria(id)).filteredOn("SUSCRIPCION_CANCELADA"::equals).hasSize(1);
    }

    @Test
    void conUnaActivaNoSePagaOtraYUnPlanInexistenteEs404() throws Exception {
        String id = pagar("MENSUAL");
        aviso(checkoutPagado("evt_f_" + id, id)).andExpect(status().isOk());

        mvc.perform(post("/api/v1/suscripciones/checkout").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planId\":\"ANUAL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("SUSCRIPCION_ACTIVA"));
        mvc.perform(post("/api/v1/suscripciones/checkout").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planId\":\"SEMANAL\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("PLAN_NO_ENCONTRADO"));
    }

    @Test
    void siStripeFallaAlCrearLaSesionResponde502() throws Exception {
        stripe.stubFor(WireMock.post(urlEqualTo("/v1/checkout/sessions"))
                .willReturn(WireMock.aResponse().withStatus(500)));

        mvc.perform(post("/api/v1/suscripciones/checkout").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planId\":\"MENSUAL\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.codigo").value("PASARELA_NO_DISPONIBLE"));
        assertThat(premium.esPremium(laura)).isFalse();
        // No queda una PENDIENTE huérfana ocupando el lugar ni auditoría de un pago que no empezó.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE inversionista_id = ?",
                Integer.class, laura)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria_evento WHERE accion = 'SUSCRIPCION_PAGO_INICIADO' AND actor_id = ?""",
                Integer.class, laura)).isZero();
        mvc.perform(get("/api/v1/suscripciones/actual").with(inversionista(laura)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("BASICA"));
    }

    @Test
    void elWebhookRechazaFirmasInvalidasYUsaSuPropioSecreto() throws Exception {
        String cuerpo = checkoutPagado("evt_g", UUID.randomUUID().toString());
        mvc.perform(post("/api/v1/suscripciones/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo).header("Stripe-Signature", "t=1,v1=falsa"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("FIRMA_INVALIDA"))
                .andExpect(jsonPath("$.traceId").exists())
                .andExpect(jsonPath("$.status").value(400));
        mvc.perform(post("/api/v1/suscripciones/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo))
                .andExpect(status().isBadRequest());
        // Un aviso de recarga (modo payment) firmado se acepta y se ignora.
        aviso("""
                {"id":"evt_h","object":"event","type":"checkout.session.completed","data":{"object":{
                "id":"cs_rec","object":"checkout.session","mode":"payment","payment_status":"paid"}}}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resultado").value("IGNORADO"));
        stripe.verify(0, WireMock.anyRequestedFor(urlPathMatching("/v1/subscriptions/.*")));
    }

    @Test
    void soloElInversionistaUsaLasSuscripciones() throws Exception {
        mvc.perform(get("/api/v1/suscripciones/actual").with(user(UUID.randomUUID().toString()).roles("COMISIONISTA")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/suscripciones/planes")).andExpect(status().isUnauthorized());
    }
}
