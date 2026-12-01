package co.edu.udistrital.accionesud.comisionistas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** HTTP 404. */
public class ComisionistaNoEncontradoException extends DomainException {

    public ComisionistaNoEncontradoException() {
        super("COMISIONISTA_NO_ENCONTRADO", "No existe el comisionista indicado");
    }
}
