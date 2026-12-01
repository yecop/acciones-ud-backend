package co.edu.udistrital.accionesud.auditoria.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Evento de auditoría en modo lectura (SCRUM-42): la vista que consulta Legal/Cumplimiento.
 *
 * <p>Se deriva de {@code auditoria_evento}: {@code tipo} es la acción, {@code referenciaId} es la
 * entidad afectada y {@code fecha} es el instante en que ocurrió. El id se devuelve tal como está
 * en la tabla para que el cliente pueda referenciar el evento.</p>
 *
 * @param id          identificador del evento en {@code auditoria_evento}.
 * @param tipo        código estable de la acción (p. ej. {@code ORDEN_CREADA}).
 * @param actorId     usuario que realizó la acción; {@code null} para procesos del sistema.
 * @param referenciaId identificador de la entidad afectada; puede ser {@code null}.
 * @param fecha       instante en que ocurrió la acción.
 * @param traceId     traceId de la solicitud que generó el evento.
 */
public record EventoAuditoria(long id,
                              String tipo,
                              UUID actorId,
                              String referenciaId,
                              Instant fecha,
                              String traceId) {

    public EventoAuditoria {
        if (id < 0) {
            throw new IllegalArgumentException("El id del evento no puede ser negativo");
        }
        Objects.requireNonNull(tipo, "El tipo de evento es obligatorio");
        Objects.requireNonNull(fecha, "La fecha del evento es obligatoria");
        Objects.requireNonNull(traceId, "El traceId del evento es obligatorio");
    }
}
