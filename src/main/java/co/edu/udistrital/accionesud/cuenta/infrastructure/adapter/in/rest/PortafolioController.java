package co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.cuenta.application.port.in.ConsultarPortafolioUseCase;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.dto.PortafolioResumenResponse;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.dto.PosicionResponse;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Adaptador de entrada (web) para el portafolio del usuario autenticado.
 * Expone los endpoints de resumen y de posiciones exigidos por SCRUM-25.
 *
 * <p>El usuario se obtiene del token (subject = id del inversionista), igual que en
 * {@code CuentaController}: nadie consulta un portafolio ajeno.</p>
 */
@RestController
@RequestMapping("/api/v1/portafolio")
public class PortafolioController {

    private final ConsultarPortafolioUseCase consultarPortafolioUseCase;

    public PortafolioController(ConsultarPortafolioUseCase consultarPortafolioUseCase) {
        this.consultarPortafolioUseCase = consultarPortafolioUseCase;
    }

    /**
     * GET /api/v1/portafolio
     * Devuelve el resumen del valor total del portafolio del inversionista autenticado.
     * Para un usuario sin posiciones refleja un portafolio vacio (valores en cero).
     */
    @GetMapping
    @PreAuthorize("hasRole('INVERSIONISTA')")
    public PortafolioResumenResponse obtenerResumen(Authentication autenticacion) {
        return PortafolioResumenResponse.desde(
                consultarPortafolioUseCase.consultarResumen(usuarioId(autenticacion).toString()));
    }

    /**
     * GET /api/v1/portafolio/posiciones
     * Devuelve el detalle de posiciones del inversionista autenticado: activo, cantidad, precio de
     * compra, valor actual (desde la cache), ganancia/perdida y su porcentaje. Para un usuario sin
     * posiciones retorna una lista vacia.
     */
    @GetMapping("/posiciones")
    @PreAuthorize("hasRole('INVERSIONISTA')")
    public List<PosicionResponse> obtenerPosiciones(Authentication autenticacion) {
        return consultarPortafolioUseCase.consultarPosiciones(usuarioId(autenticacion).toString()).stream()
                .map(PosicionResponse::desde)
                .collect(Collectors.toList());
    }

    private static UUID usuarioId(Authentication autenticacion) {
        try {
            return UUID.fromString(autenticacion.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "El token no identifica a un usuario");
        }
    }
}
