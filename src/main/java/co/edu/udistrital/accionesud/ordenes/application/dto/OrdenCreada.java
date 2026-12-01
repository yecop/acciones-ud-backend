package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.time.Instant;
import java.util.UUID;

/** Resultado estable de la creación o repetición idempotente de una orden. */
public record OrdenCreada(UUID id, String estado, Instant creadaEn, boolean repetida,
                          Instant programadaPara, String zonaHoraria) {
    public OrdenCreada(UUID id, String estado, Instant creadaEn, boolean repetida) {
        this(id, estado, creadaEn, repetida, null, null);
    }
}
