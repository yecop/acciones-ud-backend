package co.edu.udistrital.accionesud.administracion.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

import java.util.UUID;

/** El usuario que se intenta administrar no existe. HTTP 404. */
public class UsuarioNoEncontradoException extends DomainException {

    public static final String CODIGO = "USUARIO_NO_ENCONTRADO";

    public UsuarioNoEncontradoException(UUID usuarioId) {
        super(CODIGO, "No se encontró el usuario '" + usuarioId + "'");
    }
}
