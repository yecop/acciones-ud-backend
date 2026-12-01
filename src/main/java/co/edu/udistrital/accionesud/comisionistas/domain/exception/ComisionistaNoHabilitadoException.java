package co.edu.udistrital.accionesud.comisionistas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Solo se asignan comisionistas certificados y activos. HTTP 422. */
public class ComisionistaNoHabilitadoException extends DomainException {

    public ComisionistaNoHabilitadoException() {
        super("COMISIONISTA_NO_HABILITADO", "El comisionista no está activo o su certificación no está vigente");
    }
}
