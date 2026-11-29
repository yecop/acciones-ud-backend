package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import jakarta.validation.constraints.Size;

/** Cambio parcial: los campos ausentes no cambian. */
public record ActualizarEstrategiaRequest(@Size(max = 100) String nombre,
                                          @Size(max = 500) String descripcion,
                                          EstadoEstrategia estado) {
}
