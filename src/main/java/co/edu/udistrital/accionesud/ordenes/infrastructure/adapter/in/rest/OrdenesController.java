package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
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

/** Endpoints autenticados para simulación sin efectos y creación transaccional de órdenes. */
@RestController
@RequestMapping("/api/v1/ordenes")
@Tag(name = "Órdenes", description = "Simulación y creación de órdenes de inversión")
public class OrdenesController {

    private final SimularOrdenUseCase simulador;
    private final CrearOrdenUseCase creador;
    private final AccesoComisionistaPort accesoComisionista;

    public OrdenesController(SimularOrdenUseCase simulador, CrearOrdenUseCase creador,
                             AccesoComisionistaPort accesoComisionista) {
        this.simulador = simulador;
        this.creador = creador;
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

    private static UUID idAutenticado(Authentication autenticacion) {
        try {
            return UUID.fromString(autenticacion.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "El token no identifica a un usuario");
        }
    }
}
