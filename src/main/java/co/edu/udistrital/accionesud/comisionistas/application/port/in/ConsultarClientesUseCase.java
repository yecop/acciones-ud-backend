package co.edu.udistrital.accionesud.comisionistas.application.port.in;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Cliente;

import java.util.UUID;

/** Clientes con relación vigente con el comisionista (SCRUM-52). */
public interface ConsultarClientesUseCase {

    Pagina<Cliente> listarClientes(UUID comisionistaId, int pagina, int tamano);

    /** @throws co.edu.udistrital.accionesud.comisionistas.domain.exception.ClienteNoEncontradoException si no es su cliente. */
    Cliente obtenerCliente(UUID comisionistaId, UUID clienteId);
}
