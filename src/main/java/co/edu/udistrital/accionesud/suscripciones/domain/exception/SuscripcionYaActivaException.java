package co.edu.udistrital.accionesud.suscripciones.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** HTTP 409. */
public class SuscripcionYaActivaException extends ConflictoException {

    public SuscripcionYaActivaException() {
        super("SUSCRIPCION_ACTIVA", "Ya tienes una suscripción Premium activa");
    }
}
