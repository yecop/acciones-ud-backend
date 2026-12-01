package co.edu.udistrital.accionesud.suscripciones.domain.model;

/** Estados de {@code suscripcion.estado} (V14). Solo {@code ACTIVA} da acceso premium. */
public enum EstadoSuscripcion {
    /** Se creó la sesión de pago y Stripe todavía no confirma el cobro. */
    PENDIENTE,
    ACTIVA,
    /** Stripe no pudo cobrar la renovación (past_due, unpaid). */
    VENCIDA,
    /** Terminal: el usuario la canceló, Stripe la terminó o la sesión de pago venció. */
    CANCELADA;

    /** PENDIENTE y ACTIVA ocupan el único lugar por inversionista (uq_suscripcion_activa_inversionista). */
    public boolean vigente() {
        return this == PENDIENTE || this == ACTIVA;
    }
}
