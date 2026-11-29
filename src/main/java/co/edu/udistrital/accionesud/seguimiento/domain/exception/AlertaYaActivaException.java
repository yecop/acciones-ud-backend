package co.edu.udistrital.accionesud.seguimiento.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** HTTP 409. */
public class AlertaYaActivaException extends ConflictoException {

    public AlertaYaActivaException() {
        super("ALERTA_ACTIVA", "Ya tienes una alerta activa con esa condición y precio");
    }
}
