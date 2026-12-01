package co.edu.udistrital.accionesud.seguimiento.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** La acción estuvo en la watchlist: se reactiva en vez de agregarla. HTTP 409. */
public class ElementoEliminadoException extends ConflictoException {

    public ElementoEliminadoException() {
        super("ELEMENTO_ELIMINADO", "La acción está eliminada de tu watchlist; puedes reactivarla");
    }
}
