package co.edu.udistrital.accionesud.suscripciones.application.dto;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Aviso de Stripe sobre una suscripción, ya verificado (firma) y traducido por el adaptador.
 *
 * @param suscripcionId          id local (metadata {@code suscripcionId}); puede faltar en avisos de renovación.
 * @param proveedorSuscripcionId id {@code sub_...} en Stripe.
 * @param estadoProveedor        {@code status} de la suscripción en Stripe (solo en ESTADO_ACTUALIZADO).
 * @param referenciaPago         id de la factura o del evento que identifica el pago.
 * @param finPeriodo             fin del periodo pagado, si el aviso lo trae.
 */
public record EventoSuscripcion(String proveedor, String eventoId, Tipo tipo, UUID suscripcionId,
                                String proveedorSuscripcionId, String sesionPagoId, String estadoProveedor,
                                String referenciaPago, long montoCentavos, String moneda, Instant finPeriodo) {

    public enum Tipo {
        /** Checkout completado y pagado: la suscripción empieza. */
        ACTIVADA,
        /** Factura pagada (primer cobro o renovación). */
        PAGO_APROBADO,
        /** Falló el cobro de una factura. */
        PAGO_RECHAZADO,
        /** Stripe cambió el estado de la suscripción. */
        ESTADO_ACTUALIZADO,
        /** Stripe terminó la suscripción. */
        CANCELADA,
        /** La sesión de pago venció sin pagar. */
        CHECKOUT_VENCIDO,
        /** No afecta a las suscripciones. */
        IGNORADO
    }

    public EventoSuscripcion {
        Objects.requireNonNull(proveedor);
        Objects.requireNonNull(eventoId);
        Objects.requireNonNull(tipo);
    }
}
