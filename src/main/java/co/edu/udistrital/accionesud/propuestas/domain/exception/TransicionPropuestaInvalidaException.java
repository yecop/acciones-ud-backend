package co.edu.udistrital.accionesud.propuestas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** La propuesta no está en el estado que exige la acción: HTTP 409. */
public class TransicionPropuestaInvalidaException extends ConflictoException {

    public TransicionPropuestaInvalidaException(String mensaje) {
        super("TRANSICION_INVALIDA", mensaje);
    }
}
