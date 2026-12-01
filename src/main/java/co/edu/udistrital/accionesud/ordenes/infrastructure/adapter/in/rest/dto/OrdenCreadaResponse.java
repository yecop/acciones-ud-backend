package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.util.UUID;

public record OrdenCreadaResponse(UUID id, String estado, Instant creadaEn, boolean repetida,
                                  Instant programadaPara, String zonaHoraria,
                                  ZonedDateTime programadaParaLocal) {
    public static OrdenCreadaResponse desde(OrdenCreada orden) {
        ZonedDateTime local = orden.programadaPara() == null || orden.zonaHoraria() == null ? null
                : ZonedDateTime.ofInstant(orden.programadaPara(), ZoneId.of(orden.zonaHoraria()));
        return new OrdenCreadaResponse(orden.id(), orden.estado(), orden.creadaEn(), orden.repetida(),
                orden.programadaPara(), orden.zonaHoraria(), local);
    }
}
