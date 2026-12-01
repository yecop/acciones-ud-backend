package co.edu.udistrital.accionesud.propuestas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** La propuesta venció y ya no admite cambios: HTTP 409. */
public class PropuestaVencidaException extends ConflictoException {

    public PropuestaVencidaException() {
        super("PROPUESTA_VENCIDA", "La propuesta venció y ya no admite cambios");
    }
}
