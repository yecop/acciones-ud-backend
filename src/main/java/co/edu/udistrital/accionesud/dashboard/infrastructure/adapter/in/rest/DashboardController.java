package co.edu.udistrital.accionesud.dashboard.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.cuenta.application.dto.PosicionValorada;
import co.edu.udistrital.accionesud.cuenta.application.dto.ResumenPortafolio;
import co.edu.udistrital.accionesud.cuenta.application.port.in.ConsultarPortafolioUseCase;
import co.edu.udistrital.accionesud.dashboard.infrastructure.adapter.in.rest.dto.DashboardResponse;
import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarAccionesUseCase;
import co.edu.udistrital.accionesud.mercado.domain.model.Accion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Panel principal del inversionista (contrato del frontend §4.5): acciones de interés (sus
 * posiciones), resumen del portafolio y alertas. Agrega datos que ya calcula el módulo de cuenta;
 * no persiste nada por sí mismo.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@Tag(name = "Dashboard", description = "Resumen de la pantalla principal del inversionista")
public class DashboardController {

    private final ConsultarPortafolioUseCase portafolios;
    private final ConsultarAccionesUseCase acciones;

    public DashboardController(ConsultarPortafolioUseCase portafolios, ConsultarAccionesUseCase acciones) {
        this.portafolios = portafolios;
        this.acciones = acciones;
    }

    /**
     * GET /api/v1/dashboard
     * Devuelve las acciones de interés (posiciones), el resumen del portafolio y las alertas del
     * inversionista autenticado.
     */
    @GetMapping
    @PreAuthorize("hasRole('INVERSIONISTA')")
    @Operation(summary = "Resumen agregado para la pantalla principal del inversionista")
    public DashboardResponse obtener(Authentication autenticacion) {
        String usuarioId = usuarioId(autenticacion).toString();
        ResumenPortafolio resumen = portafolios.consultarResumen(usuarioId);
        List<PosicionValorada> posiciones = portafolios.consultarPosiciones(usuarioId);
        return DashboardResponse.desde(resumen, posiciones, this::catalogo);
    }

    /** Nombre de la empresa y código de mercado del catálogo; si el ticker no está, queda sin datos. */
    private Optional<Accion> catalogo(String ticker) {
        try {
            return Optional.of(acciones.obtener(ticker).accion());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static UUID usuarioId(Authentication autenticacion) {
        try {
            return UUID.fromString(autenticacion.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "El token no identifica a un usuario");
        }
    }
}
