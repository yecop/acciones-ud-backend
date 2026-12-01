package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CancelarOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ConsultarOrdenesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.CrearOrdenRequest;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.EntradaHistorialResponse;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.OrdenCreadaResponse;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.OrdenDetalleResponse;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.PaginaOrdenesResponse;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.SimularOrdenRequest;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.SimulacionOrdenResponse;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.domain.exception.AccesoDenegadoException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Endpoints autenticados para simulación sin efectos y creación transaccional de órdenes. */
@RestController
@RequestMapping("/api/v1/ordenes")
@Tag(name = "Órdenes", description = "Simulación y creación de órdenes de inversión")
public class OrdenesController {

    private final SimularOrdenUseCase simulador;
    private final CrearOrdenUseCase creador;
    private final ConsultarOrdenesUseCase consultor;
    private final CancelarOrdenUseCase cancelador;
    private final AccesoComisionistaPort accesoComisionista;

    public OrdenesController(SimularOrdenUseCase simulador, CrearOrdenUseCase creador,
                             ConsultarOrdenesUseCase consultor, CancelarOrdenUseCase cancelador,
                             AccesoComisionistaPort accesoComisionista) {
        this.simulador = simulador;
        this.creador = creador;
        this.consultor = consultor;
        this.cancelador = cancelador;
        this.accesoComisionista = accesoComisionista;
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

    @GetMapping
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Lista paginada de las órdenes del usuario con filtros opcionales")
    public PaginaOrdenesResponse listar(Authentication autenticacion,
                                        @RequestParam(required = false) String estado,
                                        @RequestParam(required = false) String ticker,
                                        @RequestParam(required = false) LadoOrden lado,
                                        @RequestParam(required = false) Instant desde,
                                        @RequestParam(required = false) Instant hasta,
                                        @RequestParam(required = false) UUID inversionistaId,
                                        @RequestParam(defaultValue = "0") int pagina,
                                        @RequestParam(defaultValue = "20") int tamano) {
        UUID titular = titular(autenticacion, inversionistaId);
        FiltroOrdenes filtro = new FiltroOrdenes(estado, ticker, lado, desde, hasta, pagina, tamano);
        return PaginaOrdenesResponse.desde(consultor.listar(titular, filtro));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Detalle de una orden del usuario")
    @ApiResponse(responseCode = "404", description = "La orden no existe o no es del usuario")
    public OrdenDetalleResponse detalle(Authentication autenticacion, @PathVariable("id") UUID id,
                                        @RequestParam(required = false) UUID inversionistaId) {
        UUID titular = titular(autenticacion, inversionistaId);
        return OrdenDetalleResponse.desde(consultor.detalle(titular, id));
    }

    @GetMapping("/{id}/historial")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Historial de estados de la orden, ordenado por fecha ascendente")
    @ApiResponse(responseCode = "404", description = "La orden no existe o no es del usuario")
    public List<EntradaHistorialResponse> historial(Authentication autenticacion, @PathVariable("id") UUID id,
                                                     @RequestParam(required = false) UUID inversionistaId) {
        UUID titular = titular(autenticacion, inversionistaId);
        return consultor.historial(titular, id).stream()
                .map(EntradaHistorialResponse::desde)
                .toList();
    }

    @PostMapping("/{id}/cancelar")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    @Operation(summary = "Cancela una orden y libera los fondos o acciones reservados")
    @ApiResponse(responseCode = "200", description = "Orden cancelada")
    @ApiResponse(responseCode = "404", description = "La orden no existe o no es del usuario")
    @ApiResponse(responseCode = "409", description = "La orden no es cancelable en su estado actual")
    public OrdenDetalleResponse cancelar(Authentication autenticacion, @PathVariable("id") UUID id,
                                         @RequestParam(required = false) UUID inversionistaId) {
        UUID actorId = idAutenticado(autenticacion);
        UUID titular = titular(autenticacion, inversionistaId);
        return OrdenDetalleResponse.desde(cancelador.cancelar(titular, actorId, id));
    }

    /**
     * Resuelve el inversionista cuyas órdenes se consultan: el propio usuario cuando es
     * INVERSIONISTA (rechaza un {@code inversionistaId} ajeno) o el cliente con relación vigente
     * cuando es COMISIONISTA (replica la lógica de acceso de {@link #crear}).
     */
    private UUID titular(Authentication autenticacion, UUID inversionistaId) {
        UUID actorId = idAutenticado(autenticacion);
        boolean esComisionista = autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_COMISIONISTA".equals(a.getAuthority()));
        if (esComisionista) {
            if (inversionistaId == null) {
                throw new ValidacionException("inversionistaId", "es obligatorio para un comisionista");
            }
            accesoComisionista.exigirAcceso(actorId, inversionistaId);
            return inversionistaId;
        }
        if (inversionistaId != null && !actorId.equals(inversionistaId)) {
            throw new AccesoDenegadoException("Solo puedes consultar tus propias órdenes");
        }
        return actorId;
    }

    private static UUID idAutenticado(Authentication autenticacion) {
        try {
            return UUID.fromString(autenticacion.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "El token no identifica a un usuario");
        }
    }
}
