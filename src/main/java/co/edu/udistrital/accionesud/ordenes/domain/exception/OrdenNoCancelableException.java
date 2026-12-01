package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/**
 * La orden no puede cancelarse porque su estado actual no lo permite (solo PENDIENTE o
 * EN_REVISION son cancelables). Se traduce a HTTP 409.
 */
public class OrdenNoCancelableException extends ConflictoException {

    public static final String CODIGO = "ORDEN_NO_CANCELABLE";

    public OrdenNoCancelableException(String estadoActual) {
        super(CODIGO, "La orden no puede cancelarse en estado " + estadoActual);
    }
}
