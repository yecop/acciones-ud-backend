package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrdenResumen(UUID id, String ticker, String lado, String tipo, String estado, int cantidad,
                           BigDecimal precioLimite, BigDecimal precioStop, BigDecimal precioReferencia,
                           BigDecimal montoReservado, boolean encolada, Instant creadaEn,
                           Instant enviadaAMercadoEn, String traceId) { }
