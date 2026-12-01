package co.edu.udistrital.accionesud.seguimiento.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** La acción no está en la watchlist del usuario. HTTP 404. */
public class ElementoNoEncontradoException extends DomainException {

    public ElementoNoEncontradoException() {
        super("ELEMENTO_NO_ENCONTRADO", "La acción no está en tu watchlist");
    }
}
