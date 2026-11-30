package co.edu.udistrital.accionesud.mercado.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/**
 * Un feriado o una restricción que se intenta dar de baja no existe para ese mercado.
 * Se traduce a HTTP 404 y evita una auditoría de baja falsa.
 */
public class ConfiguracionMercadoNoEncontradoException extends DomainException {

    public ConfiguracionMercadoNoEncontradoException(String entidad, String identificador) {
        super("CONFIGURACION_MERCADO_NO_ENCONTRADO",
                "No se encontró " + entidad + " con identificador '" + identificador + "'");
    }
}
