package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.comisionistas.domain.model.AsociacionVigente;

import java.time.Instant;
import java.util.UUID;

public record AsociacionResponse(UUID id, ComisionistaResponse comisionista, Instant asignadaEn) {

    public static AsociacionResponse desde(AsociacionVigente a) {
        return new AsociacionResponse(a.asociacion().id(), ComisionistaResponse.desde(a.comisionista()),
                a.asociacion().asignadaEn());
    }
}
