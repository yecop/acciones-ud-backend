package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** La cuenta no tiene suficientes acciones disponibles para reservar la venta. */
public class AccionesInsuficientesException extends DomainException {
    public AccionesInsuficientesException() {
        super("ACCIONES_INSUFICIENTES", "No hay acciones disponibles para vender");
    }
}
