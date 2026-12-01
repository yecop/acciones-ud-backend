package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

public class TransicionOrdenNoPermitidaException extends ConflictoException {
    public TransicionOrdenNoPermitidaException(String estado) {
        super("TRANSICION_ORDEN_NO_PERMITIDA", "No se puede cancelar una orden en estado " + estado);
    }
}
