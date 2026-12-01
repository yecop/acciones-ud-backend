package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record HistorialOrden(String estado, UUID cambiadoPorId, String motivo, Instant fecha,
                             BigDecimal precioReferencia, String traceId) { }
