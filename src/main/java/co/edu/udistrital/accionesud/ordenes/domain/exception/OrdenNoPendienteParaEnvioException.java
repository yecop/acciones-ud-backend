package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** La orden dejó de admitir envíos al bróker antes de registrar el intento. */
public final class OrdenNoPendienteParaEnvioException extends ConflictoException {

    public OrdenNoPendienteParaEnvioException() {
        super("ORDEN_NO_PENDIENTE_PARA_ENVIO", "La orden ya no está pendiente; se abortó el envío al bróker");
    }
}
