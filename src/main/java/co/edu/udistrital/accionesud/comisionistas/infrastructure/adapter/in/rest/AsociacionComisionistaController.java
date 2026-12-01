package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.comisionistas.application.port.in.GestionarAsociacionUseCase;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.AsociacionResponse;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.AsociarComisionistaRequest;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.ComisionistaResponse;
import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** El inversionista elige, cambia o deja a su comisionista (SCRUM-52). */
@Profile("!test")
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasRole('INVERSIONISTA')")
@Tag(name = "Comisionistas", description = "Asociación con comisionistas, clientes y estrategias")
public class AsociacionComisionistaController {

    private final GestionarAsociacionUseCase asociaciones;
    private final IdentificarUsuarioUseCase identificar;

    public AsociacionComisionistaController(GestionarAsociacionUseCase asociaciones,
                                            IdentificarUsuarioUseCase identificar) {
        this.asociaciones = asociaciones;
        this.identificar = identificar;
    }

    @GetMapping("/comisionistas")
    @Operation(summary = "Lista los comisionistas activos y con certificación vigente")
    public List<ComisionistaResponse> disponibles() {
        return asociaciones.listarDisponibles().stream().map(ComisionistaResponse::desde).toList();
    }

    @GetMapping("/perfil/comisionista")
    @Operation(summary = "Comisionista vigente del inversionista; 204 si no tiene")
    public ResponseEntity<AsociacionResponse> consultar(Authentication autenticacion) {
        return asociaciones.consultar(identificar.identificar(autenticacion.getName()))
                .map(a -> ResponseEntity.ok(AsociacionResponse.desde(a)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/perfil/comisionista")
    @Operation(summary = "Asigna o cambia el comisionista; un cambio finaliza la relación anterior")
    public AsociacionResponse asociar(Authentication autenticacion,
                                      @Valid @RequestBody AsociarComisionistaRequest solicitud) {
        return AsociacionResponse.desde(asociaciones.asociar(
                identificar.identificar(autenticacion.getName()), solicitud.comisionistaId()));
    }

    @DeleteMapping("/perfil/comisionista")
    @Operation(summary = "Finaliza la relación vigente; responde 204 aunque no hubiera ninguna")
    public ResponseEntity<Void> finalizar(Authentication autenticacion) {
        asociaciones.finalizar(identificar.identificar(autenticacion.getName()));
        return ResponseEntity.noContent().build();
    }
}
