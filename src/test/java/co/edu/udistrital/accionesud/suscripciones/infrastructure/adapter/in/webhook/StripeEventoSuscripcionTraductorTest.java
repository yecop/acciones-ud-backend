package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion.Tipo;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Formas de los eventos de Stripe (docs.stripe.com/billing/subscriptions/webhooks). */
class StripeEventoSuscripcionTraductorTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID LOCAL = UUID.fromString("5b1f8c1e-6a43-4c4f-9a5e-1b2c3d4e5f60");

    private static EventoSuscripcion traducir(String json) throws Exception {
        return StripeEventoSuscripcionTraductor.traducir(JSON.readTree(json));
    }

    @Test
    void checkoutDeSuscripcionPagadoActiva() throws Exception {
        EventoSuscripcion e = traducir("""
                {"id":"evt_1","type":"checkout.session.completed","data":{"object":{"id":"cs_test_1",
                "object":"checkout.session","mode":"subscription","payment_status":"paid","subscription":"sub_1",
                "invoice":"in_1","amount_total":1200,"currency":"usd","client_reference_id":"%s",
                "metadata":{"suscripcionId":"%s"}}}}""".formatted(LOCAL, LOCAL));

        assertThat(e.tipo()).isEqualTo(Tipo.ACTIVADA);
        assertThat(e.proveedor()).isEqualTo("STRIPE_SUSCRIPCIONES");
        assertThat(e.suscripcionId()).isEqualTo(LOCAL);
        assertThat(e.proveedorSuscripcionId()).isEqualTo("sub_1");
        assertThat(e.sesionPagoId()).isEqualTo("cs_test_1");
        assertThat(e.referenciaPago()).isEqualTo("in_1");
        assertThat(e.montoCentavos()).isEqualTo(1200);
    }

    @Test
    void lasSesionesDeRecargaSeIgnoran() throws Exception {
        EventoSuscripcion e = traducir("""
                {"id":"evt_2","type":"checkout.session.completed","data":{"object":{"id":"cs_test_2",
                "object":"checkout.session","mode":"payment","payment_status":"paid"}}}""");

        assertThat(e.tipo()).isEqualTo(Tipo.IGNORADO);
    }

    @Test
    void unCheckoutSinPagarSeIgnoraYUnoVencidoSeReconoce() throws Exception {
        assertThat(traducir("""
                {"id":"evt_3","type":"checkout.session.completed","data":{"object":{"id":"cs_3",
                "object":"checkout.session","mode":"subscription","payment_status":"unpaid"}}}""").tipo())
                .isEqualTo(Tipo.IGNORADO);
        EventoSuscripcion vencido = traducir("""
                {"id":"evt_4","type":"checkout.session.expired","data":{"object":{"id":"cs_4",
                "object":"checkout.session","mode":"subscription","client_reference_id":"%s"}}}""".formatted(LOCAL));
        assertThat(vencido.tipo()).isEqualTo(Tipo.CHECKOUT_VENCIDO);
        assertThat(vencido.sesionPagoId()).isEqualTo("cs_4");
        assertThat(vencido.suscripcionId()).isEqualTo(LOCAL);
    }

    @Test
    void facturaPagadaConLaApiNuevaTraeSuscripcionMetadataYFinDelPeriodo() throws Exception {
        EventoSuscripcion e = traducir("""
                {"id":"evt_5","type":"invoice.paid","data":{"object":{"id":"in_5","object":"invoice",
                "amount_paid":1200,"currency":"usd",
                "parent":{"subscription_details":{"subscription":"sub_1","metadata":{"suscripcionId":"%s"}}},
                "lines":{"data":[{"period":{"start":1795000000,"end":1797600000}}]}}}}""".formatted(LOCAL));

        assertThat(e.tipo()).isEqualTo(Tipo.PAGO_APROBADO);
        assertThat(e.proveedorSuscripcionId()).isEqualTo("sub_1");
        assertThat(e.suscripcionId()).isEqualTo(LOCAL);
        assertThat(e.referenciaPago()).isEqualTo("in_5");
        assertThat(e.finPeriodo()).isEqualTo(Instant.ofEpochSecond(1797600000));
    }

    @Test
    void facturaConLaApiAnteriorYFacturasSueltas() throws Exception {
        EventoSuscripcion fallida = traducir("""
                {"id":"evt_6","type":"invoice.payment_failed","data":{"object":{"id":"in_6","object":"invoice",
                "amount_due":1200,"currency":"usd","subscription":"sub_1"}}}""");
        assertThat(fallida.tipo()).isEqualTo(Tipo.PAGO_RECHAZADO);
        assertThat(fallida.proveedorSuscripcionId()).isEqualTo("sub_1");
        assertThat(fallida.montoCentavos()).isEqualTo(1200);

        assertThat(traducir("""
                {"id":"evt_7","type":"invoice.paid","data":{"object":{"id":"in_7","object":"invoice",
                "amount_paid":500}}}""").tipo()).isEqualTo(Tipo.IGNORADO);
    }

    @Test
    void cambiosYTerminacionDeLaSuscripcion() throws Exception {
        EventoSuscripcion cambio = traducir("""
                {"id":"evt_8","type":"customer.subscription.updated","data":{"object":{"id":"sub_1",
                "object":"subscription","status":"past_due","metadata":{"suscripcionId":"%s"},
                "items":{"data":[{"current_period_end":1797600000}]}}}}""".formatted(LOCAL));
        assertThat(cambio.tipo()).isEqualTo(Tipo.ESTADO_ACTUALIZADO);
        assertThat(cambio.estadoProveedor()).isEqualTo("past_due");
        assertThat(cambio.finPeriodo()).isEqualTo(Instant.ofEpochSecond(1797600000));

        EventoSuscripcion fin = traducir("""
                {"id":"evt_9","type":"customer.subscription.deleted","data":{"object":{"id":"sub_1",
                "object":"subscription","status":"canceled","current_period_end":1797600000}}}""");
        assertThat(fin.tipo()).isEqualTo(Tipo.CANCELADA);
        assertThat(fin.proveedorSuscripcionId()).isEqualTo("sub_1");
    }

    @Test
    void otrosEventosSeIgnoranYSinIdEsInvalido() throws Exception {
        assertThat(traducir("{\"id\":\"evt_10\",\"type\":\"customer.created\",\"data\":{\"object\":{}}}").tipo())
                .isEqualTo(Tipo.IGNORADO);
        assertThatThrownBy(() -> traducir("{\"type\":\"invoice.paid\"}")).isInstanceOf(IllegalArgumentException.class);
    }
}
