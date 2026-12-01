package co.edu.udistrital.accionesud.propuestas.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Entrada del historial de una propuesta. {@code actorId} es nulo cuando actúa el sistema. */
public record EventoPropuesta(EstadoPropuesta estado, Instant fecha, TipoActor actorTipo, UUID actorId,
                              String motivo) {

    public EventoPropuesta {
        Objects.requireNonNull(estado);
        Objects.requireNonNull(fecha);
        Objects.requireNonNull(actorTipo);
    }
}
