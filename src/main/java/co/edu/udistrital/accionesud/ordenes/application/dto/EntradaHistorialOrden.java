package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Entrada del historial de estados de una orden (tabla append-only
 * {@code orden_historial_estado}). {@code cambiadoPorId} nulo indica un cambio del sistema.
 */
public record EntradaHistorialOrden(String estado, Instant fecha, UUID cambiadoPorId, String motivo,
                                    BigDecimal precioReferencia, BigDecimal bid, BigDecimal ask,
                                    String traceId) {
}
