package co.edu.udistrital.accionesud.propuestas.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Datos para crear una propuesta; el servicio la valida. */
public record NuevaPropuesta(UUID clienteId, String titulo, String nota, UUID estrategiaId,
                             List<NuevaOrdenPropuesta> ordenes, Instant venceEn) { }
