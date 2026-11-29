package co.edu.udistrital.accionesud.suscripciones.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** HTTP 404. */
public class PlanNoEncontradoException extends DomainException {

    public PlanNoEncontradoException() {
        super("PLAN_NO_ENCONTRADO", "No existe un plan activo con ese código");
    }
}
