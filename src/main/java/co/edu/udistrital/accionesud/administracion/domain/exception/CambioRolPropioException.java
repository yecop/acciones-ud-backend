package co.edu.udistrital.accionesud.administracion.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** Un administrador no puede cambiarse su propio rol: evita autobloquearse. HTTP 409. */
public class CambioRolPropioException extends ConflictoException {

    public static final String CODIGO = "CAMBIO_ROL_PROPIO";

    public CambioRolPropioException() {
        super(CODIGO, "Un administrador no puede cambiar su propio rol");
    }
}
