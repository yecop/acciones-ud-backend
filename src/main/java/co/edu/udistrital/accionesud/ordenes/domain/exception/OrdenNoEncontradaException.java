package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;
import java.util.UUID;

/** La orden no existe o no pertenece al usuario autenticado. Se traduce a HTTP 404. */
public class OrdenNoEncontradaException extends DomainException {

    public static final String CODIGO = "ORDEN_NO_ENCONTRADA";

    public OrdenNoEncontradaException(UUID ordenId) {
        super(CODIGO, "No se encontró la orden '" + ordenId + "'");
    }
}
