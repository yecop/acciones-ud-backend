package co.edu.udistrital.accionesud.administracion.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** El parámetro de negocio no existe en el catálogo. HTTP 404. */
public class ParametroSistemaNoEncontradoException extends DomainException {

    public static final String CODIGO = "PARAMETRO_SISTEMA_NO_ENCONTRADO";

    public ParametroSistemaNoEncontradoException(String clave) {
        super(CODIGO, "No se encontró el parámetro '" + clave + "'");
    }
}
