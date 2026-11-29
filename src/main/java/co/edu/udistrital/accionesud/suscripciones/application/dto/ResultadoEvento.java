package co.edu.udistrital.accionesud.suscripciones.application.dto;

/** Qué pasó con un aviso de Stripe; el webhook responde 200 en todos los casos. */
public enum ResultadoEvento {
    PROCESADO,
    /** El mismo evento ya se había procesado: no se repite nada. */
    REPETIDO,
    /** El evento no es de suscripciones o no cambia nada. */
    IGNORADO,
    /** No corresponde a ninguna suscripción conocida. */
    SIN_SUSCRIPCION
}
