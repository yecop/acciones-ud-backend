package co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.auditoria.domain.model.EventoAuditoria;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento de auditoría con el contrato acordado para Legal/Cumplimiento (SCRUM-42):
 * {@code tipo} es la acción, {@code referenciaId} la entidad afectada y {@code fecha} el
 * instante en que ocurrió. {@code actorId} y {@code referenciaId} se incluyen aunque sean nulos.
 */
public record EventoAuditoriaResponse(long id,
                                      String tipo,
                                      @JsonInclude(JsonInclude.Include.ALWAYS) UUID actorId,
                                      @JsonInclude(JsonInclude.Include.ALWAYS) String referenciaId,
                                      Instant fecha,
                                      String traceId) {

    public static EventoAuditoriaResponse desde(EventoAuditoria evento) {
        return new EventoAuditoriaResponse(evento.id(), evento.tipo(), evento.actorId(),
                evento.referenciaId(), evento.fecha(), evento.traceId());
    }
}
