package co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.auditoria.application.dto.FiltroEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.port.in.ConsultarEventosAuditoriaUseCase;
import co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.in.rest.dto.PaginaEventosAuditoriaResponse;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Consulta de la auditoría para Legal/Cumplimiento (SCRUM-42).
 *
 * <p>Expone los eventos más recientes primero con filtros opcionales por fecha, acción y entidad.
 * Solo el rol {@code LEGAL} puede consultarla.</p>
 */
@RestController
@RequestMapping({"/api/v1/auditoria", "/auditoria"})
@PreAuthorize("hasRole('LEGAL')")
public class AuditoriaController {

    static final int TAMANO_POR_DEFECTO = 20;

    private final ConsultarEventosAuditoriaUseCase auditoria;

    public AuditoriaController(ConsultarEventosAuditoriaUseCase auditoria) {
        this.auditoria = auditoria;
    }

    @GetMapping("/eventos")
    public PaginaEventosAuditoriaResponse listar(@RequestParam(required = false) String desde,
                                                 @RequestParam(required = false) String hasta,
                                                 @RequestParam(required = false) String tipo,
                                                 @RequestParam(required = false) String referenciaId,
                                                 @RequestParam(defaultValue = "0") int pagina,
                                                 @RequestParam(defaultValue = "" + TAMANO_POR_DEFECTO) int tamano) {
        List<ValidacionException.ErrorCampo> errores = new ArrayList<>();
        if (pagina < 0) {
            errores.add(new ValidacionException.ErrorCampo("pagina", "debe ser mayor o igual a 0"));
        }
        if (tamano < 1 || tamano > FiltroEventosAuditoria.TAMANO_MAXIMO) {
            errores.add(new ValidacionException.ErrorCampo("tamano",
                    "debe estar entre 1 y " + FiltroEventosAuditoria.TAMANO_MAXIMO));
        }

        LocalDate desdeFecha = fecha(desde, "desde", errores);
        LocalDate hastaFecha = fecha(hasta, "hasta", errores);
        if (desdeFecha != null && hastaFecha != null && desdeFecha.isAfter(hastaFecha)) {
            errores.add(new ValidacionException.ErrorCampo("desde", "no puede ser posterior a 'hasta'"));
        }

        String tipoLimpio = texto(tipo, "tipo", RegistroAuditoria.MAX_ACCION, errores);
        String referenciaLimpia = texto(referenciaId, "referenciaId", RegistroAuditoria.MAX_ENTIDAD_ID, errores);
        if (!errores.isEmpty()) {
            throw new ValidacionException(errores);
        }

        // Las fechas son días completos en UTC: desde al inicio y hasta al final del día.
        Instant desdeInstante = desdeFecha == null ? null : desdeFecha.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant hastaExclusivo = hastaFecha == null ? null
                : hastaFecha.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        FiltroEventosAuditoria filtro = new FiltroEventosAuditoria(tipoLimpio, referenciaLimpia,
                desdeInstante, hastaExclusivo, pagina, tamano);
        return PaginaEventosAuditoriaResponse.desde(auditoria.listar(filtro));
    }

    private static LocalDate fecha(String valor, String campo, List<ValidacionException.ErrorCampo> errores) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(valor.strip());
        } catch (DateTimeException e) {
            errores.add(new ValidacionException.ErrorCampo(campo, "debe tener el formato YYYY-MM-DD"));
            return null;
        }
    }

    private static String texto(String valor, String campo, int maximo,
                                List<ValidacionException.ErrorCampo> errores) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        String limpio = valor.strip();
        if (limpio.length() > maximo) {
            errores.add(new ValidacionException.ErrorCampo(campo, "no puede superar " + maximo + " caracteres"));
        }
        return limpio;
    }
}
