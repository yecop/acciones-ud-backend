package co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.auditoria.application.dto.PaginaEventosAuditoria;

import java.util.List;

public record PaginaEventosAuditoriaResponse(List<EventoAuditoriaResponse> contenido,
                                             int pagina,
                                             int tamano,
                                             long totalElementos,
                                             int totalPaginas) {

    public static PaginaEventosAuditoriaResponse desde(PaginaEventosAuditoria pagina) {
        return new PaginaEventosAuditoriaResponse(
                pagina.contenido().stream().map(EventoAuditoriaResponse::desde).toList(),
                pagina.pagina(), pagina.tamano(), pagina.totalElementos(), pagina.totalPaginas());
    }
}
