package co.edu.udistrital.accionesud.propuestas.domain.model;

/** Ciclo de vida: PENDIENTE_APROBACION → APROBADA → FIRMADA, o RECHAZADA / VENCIDA. */
public enum EstadoPropuesta {
    PENDIENTE_APROBACION,
    APROBADA,
    FIRMADA,
    RECHAZADA,
    VENCIDA;

    /** Todavía puede cambiar; al pasar {@code venceEn} se considera vencida. */
    public boolean vigente() {
        return this == PENDIENTE_APROBACION || this == APROBADA;
    }
}
