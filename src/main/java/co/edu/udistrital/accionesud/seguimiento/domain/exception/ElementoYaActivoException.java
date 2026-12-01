package co.edu.udistrital.accionesud.seguimiento.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** HTTP 409. */
public class ElementoYaActivoException extends ConflictoException {

    public ElementoYaActivoException() {
        super("ELEMENTO_ACTIVO", "La acción ya está en tu watchlist");
    }
}
