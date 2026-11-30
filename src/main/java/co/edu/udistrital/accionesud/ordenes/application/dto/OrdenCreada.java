package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.time.Instant;
import java.util.UUID;

/** Resultado estable de la creación o repetición idempotente de una orden. */
public record OrdenCreada(UUID id, String estado, Instant creadaEn, boolean repetida) { }
