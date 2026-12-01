package co.edu.udistrital.accionesud.seguimiento.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** La misma regla existe inactiva: se reactiva en vez de crearla. HTTP 409. */
public class AlertaInactivaException extends ConflictoException {

    public AlertaInactivaException() {
        super("ALERTA_INACTIVA", "Ya tienes esa alerta inactiva; puedes reactivarla");
    }
}
