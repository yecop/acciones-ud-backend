package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CrearEstrategiaRequest(@NotNull UUID clienteId,
                                     @NotBlank @Size(max = 100) String nombre,
                                     @Size(max = 500) String descripcion) {
}
