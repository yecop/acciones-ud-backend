package co.edu.udistrital.accionesud.auditoria.application.port.in;

import co.edu.udistrital.accionesud.auditoria.application.dto.FiltroEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.dto.PaginaEventosAuditoria;

/** Consulta paginada de la auditoría para Legal/Cumplimiento (SCRUM-42). */
public interface ConsultarEventosAuditoriaUseCase {

    PaginaEventosAuditoria listar(FiltroEventosAuditoria filtro);
}
