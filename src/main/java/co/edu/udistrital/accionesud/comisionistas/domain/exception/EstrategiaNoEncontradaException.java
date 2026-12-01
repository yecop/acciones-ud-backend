package co.edu.udistrital.accionesud.comisionistas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Estrategia inexistente o de un cliente ajeno: HTTP 404. */
public class EstrategiaNoEncontradaException extends DomainException {

    public EstrategiaNoEncontradaException() {
        super("ESTRATEGIA_NO_ENCONTRADA", "No se encontró la estrategia");
    }
}
