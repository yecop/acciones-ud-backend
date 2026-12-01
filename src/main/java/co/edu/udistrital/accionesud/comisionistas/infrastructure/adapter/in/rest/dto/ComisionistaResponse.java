package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;

import java.time.LocalDate;
import java.util.UUID;

public record ComisionistaResponse(UUID id, String nombre, String entidadCertificadora, LocalDate certificadoHasta) {

    public static ComisionistaResponse desde(Comisionista c) {
        return new ComisionistaResponse(c.id(), c.nombre(), c.entidadCertificadora(), c.certificadoHasta());
    }
}
