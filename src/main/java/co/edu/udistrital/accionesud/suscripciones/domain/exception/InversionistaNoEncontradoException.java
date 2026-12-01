package co.edu.udistrital.accionesud.suscripciones.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** HTTP 404. */
public class InversionistaNoEncontradoException extends DomainException {

    public InversionistaNoEncontradoException() {
        super("INVERSIONISTA_NO_ENCONTRADO", "No se encontró el inversionista");
    }
}
