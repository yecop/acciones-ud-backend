package co.edu.udistrital.accionesud.comisionistas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** Nombre repetido para el mismo cliente: HTTP 409. */
public class EstrategiaDuplicadaException extends ConflictoException {

    public EstrategiaDuplicadaException() {
        super("ESTRATEGIA_DUPLICADA", "El cliente ya tiene una estrategia con ese nombre");
    }
}
