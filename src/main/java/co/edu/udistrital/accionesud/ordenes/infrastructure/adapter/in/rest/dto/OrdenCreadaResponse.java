package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import java.time.Instant;
import java.util.UUID;

public record OrdenCreadaResponse(UUID id, String estado, Instant creadaEn, boolean repetida) {
    public static OrdenCreadaResponse desde(OrdenCreada orden) {
        return new OrdenCreadaResponse(orden.id(), orden.estado(), orden.creadaEn(), orden.repetida());
    }
}
