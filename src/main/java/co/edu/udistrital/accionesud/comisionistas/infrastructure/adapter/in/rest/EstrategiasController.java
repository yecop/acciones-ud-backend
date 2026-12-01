package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.comisionistas.application.port.in.GestionarEstrategiasUseCase;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.ActualizarEstrategiaRequest;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.CrearEstrategiaRequest;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.EstrategiaResponse;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.PaginaResponse;
import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Estrategias que el comisionista guarda para cada cliente (SCRUM-52). */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/estrategias")
@PreAuthorize("hasRole('COMISIONISTA')")
@Tag(name = "Comisionistas")
public class EstrategiasController {

    private final GestionarEstrategiasUseCase estrategias;
    private final IdentificarUsuarioUseCase identificar;

    public EstrategiasController(GestionarEstrategiasUseCase estrategias, IdentificarUsuarioUseCase identificar) {
        this.estrategias = estrategias;
        this.identificar = identificar;
    }

    @GetMapping
    @Operation(summary = "Lista las estrategias de sus clientes con relación vigente")
    public PaginaResponse<EstrategiaResponse> listar(Authentication autenticacion,
                                                     @RequestParam(required = false) UUID clienteId,
                                                     @RequestParam(required = false) EstadoEstrategia estado,
                                                     @RequestParam(defaultValue = "0") int pagina,
                                                     @RequestParam(defaultValue = "20") int tamano) {
        return PaginaResponse.desde(estrategias.listar(comisionista(autenticacion), clienteId, estado, pagina,
                tamano), EstrategiaResponse::desde);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Crea una estrategia para un cliente con relación vigente")
    public EstrategiaResponse crear(Authentication autenticacion,
                                    @Valid @RequestBody CrearEstrategiaRequest solicitud) {
        return EstrategiaResponse.desde(estrategias.crear(comisionista(autenticacion), solicitud.clienteId(),
                solicitud.nombre(), solicitud.descripcion()));
    }

    @PatchMapping("/{estrategiaId}")
    @Operation(summary = "Cambia nombre, descripción o estado (ACTIVA o ARCHIVADA)")
    public EstrategiaResponse actualizar(Authentication autenticacion, @PathVariable UUID estrategiaId,
                                         @Valid @RequestBody ActualizarEstrategiaRequest solicitud) {
        return EstrategiaResponse.desde(estrategias.actualizar(comisionista(autenticacion), estrategiaId,
                solicitud.nombre(), solicitud.descripcion(), solicitud.estado()));
    }

    private UUID comisionista(Authentication autenticacion) {
        return identificar.identificar(autenticacion.getName());
    }
}
