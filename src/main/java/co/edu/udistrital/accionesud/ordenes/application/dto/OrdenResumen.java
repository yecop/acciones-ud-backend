package co.edu.udistrital.accionesud.ordenes.application.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Proyección de lectura de una orden para la lista y el detalle. Los montos viajan como
 * {@link BigDecimal} del dominio; el adaptador web los formatea como texto con 2 decimales.
 */
public record OrdenResumen(UUID id, String ticker, LadoOrden lado, String tipo, int cantidad,
                           BigDecimal precioLimite, BigDecimal precioStop, BigDecimal precioReferencia,
                           BigDecimal montoReservado, String estado, boolean encolada,
                           Instant creadaEn, Instant actualizadaEn) {
}
