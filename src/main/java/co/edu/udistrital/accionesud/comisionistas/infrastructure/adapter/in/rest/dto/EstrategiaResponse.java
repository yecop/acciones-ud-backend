package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;

import java.time.Instant;
import java.util.UUID;

public record EstrategiaResponse(UUID id, UUID clienteId, String nombre, String descripcion,
                                 EstadoEstrategia estado, Instant creadaEn) {

    public static EstrategiaResponse desde(Estrategia e) {
        return new EstrategiaResponse(e.id(), e.clienteId(), e.nombre(), e.descripcion(), e.estado(), e.creadaEn());
    }
}
