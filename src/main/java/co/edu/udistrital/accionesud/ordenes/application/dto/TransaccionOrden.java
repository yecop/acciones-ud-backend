package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransaccionOrden(UUID id, int cantidadEjecutada, BigDecimal precioEjecucion,
                               Instant ejecutadaEn, String referenciaExterna, boolean simulada,
                               String traceId) { }
