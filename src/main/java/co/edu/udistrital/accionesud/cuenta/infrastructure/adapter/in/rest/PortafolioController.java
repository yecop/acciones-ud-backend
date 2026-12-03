package co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.cuenta.application.port.in.ConsultarPortafolioUseCase;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.dto.PortafolioResumenResponse;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.dto.PosicionResponse;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Adaptador de entrada (web) para el portafolio del usuario autenticado.
 * Expone los endpoints de resumen y de posiciones exigidos por SCRUM-25.
 *
 * <p>El usuario se obtiene del token (subject = id del inversionista), igual que en
 * {@code CuentaController}: nadie consulta un portafolio ajeno, salvo un COMISIONISTA con relación
 * vigente que pasa {@code inversionistaId} en las posiciones.</p>
 */
@RestController
@RequestMapping("/api/v1/portafolio")
public class PortafolioController {

    private final ConsultarPortafolioUseCase consultarPortafolioUseCase;
    private final AccesoComisionistaPort accesoComisionista;

    public PortafolioController(ConsultarPortafolioUseCase consultarPortafolioUseCase,
                                AccesoComisionistaPort accesoComisionista) {
        this.consultarPortafolioUseCase = consultarPortafolioUseCase;
        this.accesoComisionista = accesoComisionista;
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
     * posiciones retorna una lista vacia. Un COMISIONISTA debe indicar {@code inversionistaId} de un
     * cliente con relacion vigente (403 {@code ACCESO_DENEGADO} si no lo es).
     */
    @GetMapping("/posiciones")
    @PreAuthorize("hasAnyRole('INVERSIONISTA', 'COMISIONISTA')")
    public List<PosicionResponse> obtenerPosiciones(Authentication autenticacion,
                                                    @RequestParam(required = false) UUID inversionistaId) {
        UUID titular = TitularConsultado.resolver(autenticacion, inversionistaId, accesoComisionista, true);
        return consultarPortafolioUseCase.consultarPosiciones(titular.toString()).stream()
                .map(PosicionResponse::desde)
                .collect(Collectors.toList());
    }

    private static UUID usuarioId(Authentication autenticacion) {
        return TitularConsultado.usuarioId(autenticacion);
    }
}
