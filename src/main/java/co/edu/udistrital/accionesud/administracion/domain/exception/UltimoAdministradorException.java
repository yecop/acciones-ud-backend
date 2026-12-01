package co.edu.udistrital.accionesud.administracion.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** El cambio dejaría el sistema sin ningún administrador activo. HTTP 409. */
public class UltimoAdministradorException extends ConflictoException {

    public static final String CODIGO = "ULTIMO_ADMINISTRADOR";

    public UltimoAdministradorException() {
        super(CODIGO, "No se puede dejar el sistema sin administradores activos");
    }
}
