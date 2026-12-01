package co.edu.udistrital.accionesud.propuestas.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Propuesta de órdenes de un comisionista a su cliente, dentro de una relación
 * ({@code asignacionId}). {@code relacionVigente} indica si esa relación sigue activa.
 */
public record Propuesta(UUID id, UUID asignacionId, boolean relacionVigente,
                        UUID clienteId, String clienteNombre, UUID comisionistaId, String comisionistaNombre,
                        UUID estrategiaId, String estrategiaNombre, String titulo, String nota,
                        EstadoPropuesta estado, String motivoRechazo, List<OrdenPropuesta> ordenes,
                        Instant creadaEn, Instant venceEn, Instant actualizadaEn) {

    public Propuesta {
        Objects.requireNonNull(id);
        Objects.requireNonNull(asignacionId);
        Objects.requireNonNull(clienteId);
        Objects.requireNonNull(comisionistaId);
        Objects.requireNonNull(titulo);
        Objects.requireNonNull(estado);
        Objects.requireNonNull(creadaEn);
        Objects.requireNonNull(venceEn);
        Objects.requireNonNull(actualizadaEn);
        ordenes = List.copyOf(ordenes);
    }

    /** Seguía vigente pero ya pasó su fecha de vencimiento (el job todavía no la marcó). */
    public boolean vencidaEn(Instant ahora) {
        return estado.vigente() && !venceEn.isAfter(ahora);
    }

    /** Estado que ve el usuario: una vigente con la fecha cumplida ya es VENCIDA. */
    public EstadoPropuesta estadoEn(Instant ahora) {
        return vencidaEn(ahora) ? EstadoPropuesta.VENCIDA : estado;
    }

    public List<UUID> ordenesCreadas() {
        return ordenes.stream().map(OrdenPropuesta::ordenId).filter(Objects::nonNull).toList();
    }
}
