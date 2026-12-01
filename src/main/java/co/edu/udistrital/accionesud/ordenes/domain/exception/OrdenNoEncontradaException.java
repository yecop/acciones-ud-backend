package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

public class OrdenNoEncontradaException extends DomainException {
    public OrdenNoEncontradaException() { super("NO_ENCONTRADO", "No se encontró la orden solicitada"); }
}
