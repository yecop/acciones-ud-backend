package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook;

import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion.Tipo;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Traduce un evento de Stripe (ya verificado) al aviso de suscripciones.
 *
 * <ul>
 *   <li>{@code checkout.session.completed} en modo {@code subscription} y pagado → ACTIVADA.</li>
 *   <li>{@code checkout.session.expired} en modo {@code subscription} → CHECKOUT_VENCIDO.</li>
 *   <li>{@code invoice.paid} → PAGO_APROBADO; {@code invoice.payment_failed} → PAGO_RECHAZADO.</li>
 *   <li>{@code customer.subscription.updated} → ESTADO_ACTUALIZADO; {@code .deleted} → CANCELADA.</li>
 *   <li>Lo demás (incluidas las sesiones de recarga, modo {@code payment}) → IGNORADO.</li>
 * </ul>
 *
 * <p>Lee los campos de las versiones de la API anteriores y posteriores a 2025-03-31 (la factura
 * movió la suscripción a {@code parent.subscription_details} y el fin del periodo pasó a los items).</p>
 */
public final class StripeEventoSuscripcionTraductor {

    /** Separado de las recargas ({@code STRIPE}) para que el mismo evento no se descarte como repetido. */
    public static final String PROVEEDOR = "STRIPE_SUSCRIPCIONES";

    private StripeEventoSuscripcionTraductor() {
    }

    public static EventoSuscripcion traducir(JsonNode evento) {
        String eventoId = evento.path("id").asText("");
        if (eventoId.isBlank()) {
            throw new IllegalArgumentException("El evento de Stripe no trae id");
        }
        String tipo = evento.path("type").asText("");
        JsonNode objeto = evento.path("data").path("object");
        String clase = objeto.path("object").asText("");

        return switch (tipo) {
            case "checkout.session.completed", "checkout.session.expired" ->
                    "checkout.session".equals(clase) && "subscription".equals(objeto.path("mode").asText())
                            ? sesion(eventoId, tipo, objeto) : ignorado(eventoId);
            case "invoice.paid", "invoice.payment_failed" ->
                    "invoice".equals(clase) ? factura(eventoId, tipo, objeto) : ignorado(eventoId);
            case "customer.subscription.updated", "customer.subscription.deleted" ->
                    "subscription".equals(clase) ? suscripcion(eventoId, tipo, objeto) : ignorado(eventoId);
            default -> ignorado(eventoId);
        };
    }

    private static EventoSuscripcion sesion(String eventoId, String tipo, JsonNode sesion) {
        Tipo resultado;
        if ("checkout.session.expired".equals(tipo)) {
            resultado = Tipo.CHECKOUT_VENCIDO;
        } else {
            String pago = sesion.path("payment_status").asText();
            resultado = "paid".equals(pago) || "no_payment_required".equals(pago) ? Tipo.ACTIVADA : Tipo.IGNORADO;
        }
        UUID local = uuid(texto(sesion.path("metadata"), "suscripcionId"));
        if (local == null) {
            local = uuid(texto(sesion, "client_reference_id"));
        }
        String factura = texto(sesion, "invoice");
        return new EventoSuscripcion(PROVEEDOR, eventoId, resultado, local, texto(sesion, "subscription"),
                texto(sesion, "id"), null, factura != null ? factura : texto(sesion, "id"),
                sesion.path("amount_total").asLong(-1), texto(sesion, "currency"), null);
    }

    private static EventoSuscripcion factura(String eventoId, String tipo, JsonNode factura) {
        JsonNode detalles = factura.path("parent").path("subscription_details");
        String suscripcion = texto(detalles, "subscription");
        if (suscripcion == null) {
            suscripcion = texto(factura, "subscription");
        }
        JsonNode metadata = detalles.path("metadata");
        if (metadata.isMissingNode()) {
            metadata = factura.path("subscription_details").path("metadata");
        }
        if (suscripcion == null && metadata.isMissingNode()) {
            return ignorado(eventoId); // factura que no es de una suscripción
        }
        boolean pagada = "invoice.paid".equals(tipo);
        long monto = factura.path(pagada ? "amount_paid" : "amount_due").asLong(-1);
        Instant fin = segundos(factura.path("lines").path("data").path(0).path("period").path("end"));
        return new EventoSuscripcion(PROVEEDOR, eventoId, pagada ? Tipo.PAGO_APROBADO : Tipo.PAGO_RECHAZADO,
                uuid(texto(metadata, "suscripcionId")), suscripcion, null, null, texto(factura, "id"), monto,
                texto(factura, "currency"), fin);
    }

    private static EventoSuscripcion suscripcion(String eventoId, String tipo, JsonNode suscripcion) {
        Instant fin = segundos(suscripcion.path("current_period_end"));
        if (fin == null) {
            fin = segundos(suscripcion.path("items").path("data").path(0).path("current_period_end"));
        }
        Tipo resultado = "customer.subscription.deleted".equals(tipo) ? Tipo.CANCELADA : Tipo.ESTADO_ACTUALIZADO;
        return new EventoSuscripcion(PROVEEDOR, eventoId, resultado,
                uuid(texto(suscripcion.path("metadata"), "suscripcionId")), texto(suscripcion, "id"), null,
                texto(suscripcion, "status"), null, -1, null, fin);
    }

    private static EventoSuscripcion ignorado(String eventoId) {
        return new EventoSuscripcion(PROVEEDOR, eventoId, Tipo.IGNORADO, null, null, null, null, null, -1, null,
                null);
    }

    private static String texto(JsonNode nodo, String campo) {
        JsonNode valor = nodo.path(campo);
        return valor.isTextual() && !valor.asText().isBlank() ? valor.asText() : null;
    }

    private static Instant segundos(JsonNode valor) {
        return valor.canConvertToLong() && valor.asLong() > 0 ? Instant.ofEpochSecond(valor.asLong()) : null;
    }

    private static UUID uuid(String valor) {
        if (valor == null) {
            return null;
        }
        try {
            return UUID.fromString(valor);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
