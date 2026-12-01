package co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto.PaginaResponse;
import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import co.edu.udistrital.accionesud.propuestas.application.port.in.GestionarPropuestasUseCase;
import co.edu.udistrital.accionesud.propuestas.domain.model.EstadoPropuesta;
import co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest.dto.CrearPropuestaRequest;
import co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest.dto.PropuestaResponse;
import co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest.dto.RechazarPropuestaRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Propuestas de órdenes (SCRUM-53). El comisionista crea y firma; el cliente aprueba o rechaza.
 * Lo ajeno responde 404 sin revelar si existe.
 */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/propuestas")
@Tag(name = "Propuestas")
public class PropuestasController {

    private final GestionarPropuestasUseCase propuestas;
    private final IdentificarUsuarioUseCase identificar;

    public PropuestasController(GestionarPropuestasUseCase propuestas, IdentificarUsuarioUseCase identificar) {
        this.propuestas = propuestas;
        this.identificar = identificar;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Propuestas del cliente o del comisionista; filtros estado y clienteId")
    public PaginaResponse<PropuestaResponse> listar(Authentication autenticacion,
                                                    @RequestParam(required = false) EstadoPropuesta estado,
                                                    @RequestParam(required = false) UUID clienteId,
                                                    @RequestParam(defaultValue = "0") int pagina,
                                                    @RequestParam(defaultValue = "20") int tamano) {
        UUID usuario = usuario(autenticacion);
        var resultado = esComisionista(autenticacion)
                ? propuestas.listarDeComisionista(usuario, clienteId, estado, pagina, tamano)
                : propuestas.listarDeInversionista(usuario, estado, pagina, tamano);
        return PaginaResponse.desde(resultado, PropuestaResponse::resumen);
    }

    @GetMapping("/{propuestaId}")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Detalle con historial; 404 si no es tuya")
    public PropuestaResponse obtener(Authentication autenticacion, @PathVariable UUID propuestaId) {
        UUID usuario = usuario(autenticacion);
        return PropuestaResponse.detalle(esComisionista(autenticacion)
                ? propuestas.obtenerComoComisionista(usuario, propuestaId)
                : propuestas.obtenerComoInversionista(usuario, propuestaId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('COMISIONISTA')")
    @Operation(summary = "Crea una propuesta para un cliente con relación vigente")
    public PropuestaResponse crear(Authentication autenticacion, @RequestBody CrearPropuestaRequest solicitud) {
        return PropuestaResponse.detalle(propuestas.crear(usuario(autenticacion), solicitud.aSolicitud()));
    }

    @PostMapping("/{propuestaId}/aprobar")
    @PreAuthorize("hasRole('INVERSIONISTA')")
    @Operation(summary = "El cliente aprueba la propuesta")
    public PropuestaResponse aprobar(Authentication autenticacion, @PathVariable UUID propuestaId) {
        return PropuestaResponse.detalle(propuestas.aprobar(usuario(autenticacion), propuestaId));
    }

    @PostMapping("/{propuestaId}/rechazar")
    @PreAuthorize("hasRole('INVERSIONISTA')")
    @Operation(summary = "El cliente rechaza la propuesta con un motivo")
    public PropuestaResponse rechazar(Authentication autenticacion, @PathVariable UUID propuestaId,
                                      @RequestBody(required = false) RechazarPropuestaRequest solicitud) {
        return PropuestaResponse.detalle(propuestas.rechazar(usuario(autenticacion), propuestaId,
                solicitud == null ? null : solicitud.motivo()));
    }

    @PostMapping("/{propuestaId}/firmar")
    @PreAuthorize("hasRole('COMISIONISTA')")
    @Operation(summary = "El comisionista firma una propuesta aprobada y se crean las órdenes del cliente")
    public PropuestaResponse firmar(Authentication autenticacion, @PathVariable UUID propuestaId) {
        return PropuestaResponse.detalle(propuestas.firmar(usuario(autenticacion), propuestaId));
    }

    private UUID usuario(Authentication autenticacion) {
        return identificar.identificar(autenticacion.getName());
    }

    private static boolean esComisionista(Authentication autenticacion) {
        return autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_COMISIONISTA".equals(a.getAuthority()));
    }
}
