package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Resultado observable de la liquidación de una comisión (SCRUM-45). */
public record ResultadoLiquidacionComision(UUID transaccionId, UUID ordenId, BigDecimal porcentaje,
                                           BigDecimal montoTotal, BigDecimal montoPlataforma,
                                           BigDecimal montoComisionista, UUID comisionistaId,
                                           Instant liquidadaEn, String traceId, boolean nueva) {
}
