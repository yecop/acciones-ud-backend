package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record AsociarComisionistaRequest(@NotNull UUID comisionistaId) {
}
