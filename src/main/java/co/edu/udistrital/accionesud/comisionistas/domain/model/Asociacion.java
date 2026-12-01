package co.edu.udistrital.accionesud.comisionistas.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Relación inversionista–comisionista; está vigente mientras {@code finalizadaEn} sea nula. */
public record Asociacion(UUID id, UUID inversionistaId, UUID comisionistaId, Instant asignadaEn,
                         Instant finalizadaEn) {

    public Asociacion {
        Objects.requireNonNull(id);
        Objects.requireNonNull(inversionistaId);
        Objects.requireNonNull(comisionistaId);
        Objects.requireNonNull(asignadaEn);
    }

    public static Asociacion nueva(UUID inversionistaId, UUID comisionistaId, Instant ahora) {
        return new Asociacion(UUID.randomUUID(), inversionistaId, comisionistaId, ahora, null);
    }

    public boolean vigente() {
        return finalizadaEn == null;
    }
}
