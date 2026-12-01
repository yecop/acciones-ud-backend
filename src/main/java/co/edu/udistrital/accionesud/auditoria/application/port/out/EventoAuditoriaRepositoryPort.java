package co.edu.udistrital.accionesud.auditoria.application.port.out;

import co.edu.udistrital.accionesud.auditoria.application.dto.FiltroEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.dto.PaginaEventosAuditoria;

/** Lectura paginada de {@code auditoria_evento}; la tabla sigue siendo inmutable (SCRUM-42). */
public interface EventoAuditoriaRepositoryPort {

    PaginaEventosAuditoria listar(FiltroEventosAuditoria filtro);
}
