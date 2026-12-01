package co.edu.udistrital.accionesud.comisionistas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Cliente inexistente o sin relación vigente con el comisionista: HTTP 404, sin revelar cuál de los dos. */
public class ClienteNoEncontradoException extends DomainException {

    public ClienteNoEncontradoException() {
        super("CLIENTE_NO_ENCONTRADO", "No se encontró el cliente");
    }
}
