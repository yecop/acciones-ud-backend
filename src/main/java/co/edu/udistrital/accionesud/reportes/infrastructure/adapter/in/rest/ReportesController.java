package co.edu.udistrital.accionesud.reportes.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import co.edu.udistrital.accionesud.reportes.application.port.in.ConsultarReportesUseCase;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;

@Profile("!test")
@RestController
@RequestMapping("/api/v1/reportes")
@Tag(name = "Reportes")
public class ReportesController {
    private final ConsultarReportesUseCase reportes;
    private final IdentificarUsuarioUseCase identificar;

    public ReportesController(ConsultarReportesUseCase reportes, IdentificarUsuarioUseCase identificar) {
        this.reportes = reportes;
        this.identificar = identificar;
    }

    @GetMapping("/usuario")
    @PreAuthorize("hasRole('INVERSIONISTA')")
    @Operation(summary = "Reporte JSON del inversionista autenticado")
    public Map<String, Object> usuario(Authentication authentication,
            @RequestParam(required = false) String desde, @RequestParam(required = false) String hasta,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "50") int tamano) {
        return reportes.deInversionista(usuarioId(authentication), instante("desde", desde),
                instante("hasta", hasta), pagina, tamano);
    }

    @GetMapping("/comisionista")
    @PreAuthorize("hasRole('COMISIONISTA')")
    @Operation(summary = "Reporte JSON de un cliente vigente del comisionista autenticado")
    public Map<String, Object> comisionista(Authentication authentication,
            @RequestParam(required = false) UUID clienteId,
            @RequestParam(required = false) String desde, @RequestParam(required = false) String hasta,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "50") int tamano) {
        return reportes.deComisionista(usuarioId(authentication), clienteId, instante("desde", desde),
                instante("hasta", hasta), pagina, tamano);
    }

    private UUID usuarioId(Authentication authentication) {
        return identificar.identificar(authentication.getName());
    }

    private static java.time.Instant instante(String campo, String valor) {
        if (valor == null || valor.isBlank()) return null;
        try {
            return OffsetDateTime.parse(valor).toInstant();
        } catch (DateTimeParseException ex) {
            throw new ValidacionException(campo, "debe ser un instante ISO-8601 con offset");
        }
    }
}
