package co.edu.udistrital.accionesud.propuestas.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Cliente inexistente o sin relación vigente con el comisionista: HTTP 404. */
public class ClienteNoAsignadoException extends DomainException {

    public ClienteNoAsignadoException() {
        super("CLIENTE_NO_ENCONTRADO", "No se encontró el cliente");
    }
}
