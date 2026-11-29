package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.comisionistas.application.port.in.ConsultarClientesUseCase;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.ClienteResponse;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.PaginaResponse;
import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Clientes con relación vigente con el comisionista autenticado (SCRUM-52). */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/clientes")
@PreAuthorize("hasRole('COMISIONISTA')")
@Tag(name = "Comisionistas")
public class ClientesController {

    private final ConsultarClientesUseCase clientes;
    private final IdentificarUsuarioUseCase identificar;

    public ClientesController(ConsultarClientesUseCase clientes, IdentificarUsuarioUseCase identificar) {
        this.clientes = clientes;
        this.identificar = identificar;
    }

    @GetMapping
    @Operation(summary = "Lista los clientes con relación vigente")
    public PaginaResponse<ClienteResponse> listar(Authentication autenticacion,
                                                  @RequestParam(defaultValue = "0") int pagina,
                                                  @RequestParam(defaultValue = "20") int tamano) {
        return PaginaResponse.desde(clientes.listarClientes(comisionista(autenticacion), pagina, tamano),
                ClienteResponse::desde);
    }

    @GetMapping("/{clienteId}")
    @Operation(summary = "Detalle del cliente; 404 si no existe o no es su cliente")
    public ClienteResponse obtener(Authentication autenticacion, @PathVariable UUID clienteId) {
        return ClienteResponse.desde(clientes.obtenerCliente(comisionista(autenticacion), clienteId));
    }

    private UUID comisionista(Authentication autenticacion) {
        return identificar.identificar(autenticacion.getName());
    }
}
