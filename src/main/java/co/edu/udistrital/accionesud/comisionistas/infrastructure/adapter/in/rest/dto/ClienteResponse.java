package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.comisionistas.domain.model.Cliente;

import java.time.Instant;
import java.util.UUID;

public record ClienteResponse(UUID id, String nombre, String correo, String nivelExperiencia, String nivelRiesgo,
                              Instant asociadoDesde) {

    public static ClienteResponse desde(Cliente c) {
        return new ClienteResponse(c.id(), c.nombre(), c.correo(), c.nivelExperiencia(), c.nivelRiesgo(),
                c.asociadoDesde());
    }
}
