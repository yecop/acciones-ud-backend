package co.edu.udistrital.accionesud.propuestas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Propuesta inexistente o ajena: HTTP 404, sin revelar cuál de los dos. */
public class PropuestaNoEncontradaException extends DomainException {

    public PropuestaNoEncontradaException() {
        super("PROPUESTA_NO_ENCONTRADA", "No se encontró la propuesta");
    }
}
