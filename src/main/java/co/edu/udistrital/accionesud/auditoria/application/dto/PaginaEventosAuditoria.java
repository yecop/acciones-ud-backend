package co.edu.udistrital.accionesud.auditoria.application.dto;

import co.edu.udistrital.accionesud.auditoria.domain.model.EventoAuditoria;

import java.util.List;

/** Página de eventos de auditoría, más recientes primero (SCRUM-42). */
public record PaginaEventosAuditoria(List<EventoAuditoria> contenido,
                                     int pagina,
                                     int tamano,
                                     long totalElementos) {

    public PaginaEventosAuditoria {
        contenido = List.copyOf(contenido);
    }

    public int totalPaginas() {
        return (int) ((totalElementos + tamano - 1) / tamano);
    }
}
