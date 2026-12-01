package co.edu.udistrital.accionesud.auditoria.application.service;

import co.edu.udistrital.accionesud.auditoria.application.dto.FiltroEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.dto.PaginaEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.port.in.ConsultarEventosAuditoriaUseCase;
import co.edu.udistrital.accionesud.auditoria.application.port.out.EventoAuditoriaRepositoryPort;

import java.util.Objects;

/**
 * Consulta de auditoría (SCRUM-42). No escribe ni modifica eventos: la auditoría es append-only
 * y su integridad la garantiza la base de datos.
 */
public class AuditoriaService implements ConsultarEventosAuditoriaUseCase {

    private final EventoAuditoriaRepositoryPort eventos;

    public AuditoriaService(EventoAuditoriaRepositoryPort eventos) {
        this.eventos = Objects.requireNonNull(eventos);
    }

    @Override
    public PaginaEventosAuditoria listar(FiltroEventosAuditoria filtro) {
        return eventos.listar(Objects.requireNonNull(filtro, "El filtro es obligatorio"));
    }
}
