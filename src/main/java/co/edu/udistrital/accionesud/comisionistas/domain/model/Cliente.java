package co.edu.udistrital.accionesud.comisionistas.domain.model;

import java.time.Instant;
import java.util.UUID;

/** Inversionista visto por su comisionista mientras la relación está vigente. */
public record Cliente(UUID id, String nombre, String correo, String nivelExperiencia, String nivelRiesgo,
                      Instant asociadoDesde) {
}
