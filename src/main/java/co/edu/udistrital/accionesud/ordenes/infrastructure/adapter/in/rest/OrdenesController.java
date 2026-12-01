package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.service.ConsultarOrdenesService;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.HistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.TransaccionOrden;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.CrearOrdenRequest;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.OrdenCreadaResponse;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.SimularOrdenRequest;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.SimulacionOrdenResponse;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.domain.exception.AccesoDenegadoException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import java.time.Instant;

/** Endpoints autenticados para simulación sin efectos y creación transaccional de órdenes. */
@RestController
@RequestMapping("/api/v1/ordenes")
@Tag(name = "Órdenes", description = "Simulación y creación de órdenes de inversión")
public class OrdenesController {

    private final SimularOrdenUseCase simulador;
    private final CrearOrdenUseCase creador;
    private final AccesoComisionistaPort accesoComisionista;
    private final ConsultarOrdenesService consultas;

    public OrdenesController(SimularOrdenUseCase simulador, CrearOrdenUseCase creador,
                             AccesoComisionistaPort accesoComisionista, ConsultarOrdenesService consultas) {
        this.simulador = simulador;
        this.creador = creador;
        this.accesoComisionista = accesoComisionista;
        this.consultas = consultas;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Consulta las órdenes propias o de un cliente autorizado")
    public PaginaOrdenes<OrdenResumen> listar(Authentication auth,
            @RequestParam(required = false) UUID inversionistaId,
            @RequestParam(required = false) String estado, @RequestParam(required = false) String ticker,
            @RequestParam(required = false) Instant desde, @RequestParam(required = false) Instant hasta,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "20") int tamano) {
        UUID inversionista = inversionistaAutorizado(auth, inversionistaId);
        return consultas.listar(inversionista, estado, ticker, desde, hasta, pagina, tamano);
    }

    @GetMapping("/{ordenId}")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Consulta el detalle de una orden autorizada")
    public OrdenResumen buscar(Authentication auth, @PathVariable UUID ordenId,
                               @RequestParam(required = false) UUID inversionistaId) {
        return consultas.buscar(inversionistaAutorizado(auth, inversionistaId), ordenId);
    }

    @GetMapping("/{ordenId}/historial")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Consulta el historial de estados de una orden")
    public PaginaOrdenes<HistorialOrden> historial(Authentication auth, @PathVariable UUID ordenId,
            @RequestParam(required = false) UUID inversionistaId,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "20") int tamano) {
        return consultas.historial(inversionistaAutorizado(auth, inversionistaId), ordenId, pagina, tamano);
    }

    @GetMapping("/{ordenId}/transacciones")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Consulta ejecuciones asociadas a una orden")
    public PaginaOrdenes<TransaccionOrden> transacciones(Authentication auth, @PathVariable UUID ordenId,
            @RequestParam(required = false) UUID inversionistaId,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "20") int tamano) {
        return consultas.transacciones(inversionistaAutorizado(auth, inversionistaId), ordenId, pagina, tamano);
    }

    @PostMapping({"/{ordenId}/cancelacion", "/{ordenId}/cancelar"})
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Cancela una orden pendiente no enviada al broker")
    @ApiResponse(responseCode = "204", description = "Orden cancelada y reservas liberadas")
    @ApiResponse(responseCode = "409", description = "La transición de estado no permite cancelar")
    public ResponseEntity<Void> cancelar(Authentication auth, @PathVariable UUID ordenId,
            @RequestParam(required = false) UUID inversionistaId) {
        UUID actorId = idAutenticado(auth);
        UUID inversionista = inversionistaAutorizado(auth, inversionistaId);
        consultas.cancelar(inversionista, ordenId, actorId);
        return ResponseEntity.noContent().build();
    }

    private UUID inversionistaAutorizado(Authentication auth, UUID solicitado) {
        UUID actor = idAutenticado(auth);
        boolean comisionista = auth.getAuthorities().stream().anyMatch(a -> "ROLE_COMISIONISTA".equals(a.getAuthority()));
        if (comisionista) {
            if (solicitado == null) throw new ValidacionException("inversionistaId", "es obligatorio para un comisionista");
            accesoComisionista.exigirAcceso(actor, solicitado);
            return solicitado;
        }
        if (solicitado != null && !actor.equals(solicitado))
            throw new AccesoDenegadoException("El inversionista solo puede consultar sus propias órdenes");
        return actor;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Crea una orden y reserva fondos o acciones")
    @ApiResponse(responseCode = "201", description = "Orden creada")
    @ApiResponse(responseCode = "200", description = "Orden ya creada para esta clave idempotente")
    @ApiResponse(responseCode = "409", description = "Clave idempotente en conflicto o mercado cerrado")
    public ResponseEntity<OrdenCreadaResponse> crear(Authentication autenticacion,
                                     @Parameter(in = ParameterIn.HEADER, name = "Idempotency-Key", required = true,
                                             description = "Clave única de la solicitud; máximo 80 caracteres")
                                     @RequestHeader("Idempotency-Key") String claveIdempotencia,
                                     @Valid @RequestBody CrearOrdenRequest solicitud) {
        UUID actorId = idAutenticado(autenticacion);
        boolean esComisionista = autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_COMISIONISTA".equals(a.getAuthority()));
        UUID inversionistaId;
        UUID comisionistaId = null;
        if (esComisionista) {
            inversionistaId = solicitud.inversionistaId();
            if (inversionistaId == null) throw new ValidacionException("inversionistaId", "es obligatorio para un comisionista");
            accesoComisionista.exigirAcceso(actorId, inversionistaId);
            comisionistaId = actorId;
        } else {
            inversionistaId = actorId;
            if (solicitud.inversionistaId() != null && !actorId.equals(solicitud.inversionistaId())) {
                throw new AccesoDenegadoException("El inversionista solo puede crear órdenes para su propia cuenta");
            }
            comisionistaId = accesoComisionista.comisionistaVigenteDe(inversionistaId).orElse(null);
        }
        OrdenCreadaResponse respuesta = OrdenCreadaResponse.desde(creador.crear(inversionistaId, actorId, solicitud.ticker(),
                solicitud.lado(), comisionistaId, solicitud.tipo(), solicitud.cantidad(),
                solicitud.precioLimite(), solicitud.precioStop(), claveIdempotencia, comisionistaId != null,
                Boolean.TRUE.equals(solicitud.confirmarEncolamiento())));
        return ResponseEntity.status(respuesta.repetida() ? HttpStatus.OK : HttpStatus.CREATED).body(respuesta);
    }

    @PostMapping("/simulacion")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Simula el costo de una orden sin crearla ni reservar saldo")
    public SimulacionOrdenResponse simular(Authentication autenticacion,
                                            @Valid @RequestBody SimularOrdenRequest solicitud) {
        UUID actorId = idAutenticado(autenticacion);
        boolean esComisionista = autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_COMISIONISTA".equals(a.getAuthority()));
        UUID inversionistaId;
        if (esComisionista) {
            inversionistaId = solicitud.inversionistaId();
            if (inversionistaId == null) {
                throw new ValidacionException("inversionistaId", "es obligatorio para un comisionista");
            }
            accesoComisionista.exigirAcceso(actorId, inversionistaId);
        } else {
            inversionistaId = actorId;
            if (solicitud.inversionistaId() != null && !actorId.equals(solicitud.inversionistaId())) {
                throw new AccesoDenegadoException("El inversionista solo puede simular para su propia cuenta");
            }
            esComisionista = accesoComisionista.comisionistaVigenteDe(inversionistaId).isPresent();
        }
        return SimulacionOrdenResponse.desde(simulador.simular(inversionistaId, solicitud.ticker(),
                solicitud.lado(), solicitud.tipo(), solicitud.cantidad(), solicitud.precioLimite(),
                solicitud.precioStop(), esComisionista));
    }

    private static UUID idAutenticado(Authentication autenticacion) {
        try {
            return UUID.fromString(autenticacion.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "El token no identifica a un usuario");
        }
    }
}
