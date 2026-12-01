package co.edu.udistrital.accionesud.seguimiento.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Alerta inexistente o de otro usuario. HTTP 404. */
public class AlertaNoEncontradaException extends DomainException {

    public AlertaNoEncontradaException() {
        super("ALERTA_NO_ENCONTRADA", "No se encontró la alerta");
    }
}
