package co.edu.udistrital.accionesud.ordenes.application.dto;

import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Solicitud de ejecución simulada para un mercado internacional (SCRUM-44).
 *
 * @param ordenId      id de la orden ya creada; se usa como {@code idCliente} del broker.
 * @param cuentaId     cuenta de la orden, necesaria para el evento de dominio.
 * @param ticker       ticker internacional (HSBA, 7203, BHP, ...).
 * @param lado         compra o venta.
 * @param cantidad     cantidad de la orden.
 * @param tipo         tipo de orden del contrato común.
 * @param precioLimite obligatorio para LIMIT.
 * @param precioStop   obligatorio para STOP_LOSS y TAKE_PROFIT.
 * @param actorId      usuario que solicita la ejecución; {@code null} si la inicia el sistema.
 */
public record SolicitudEjecucionInternacional(UUID ordenId, UUID cuentaId, String ticker,
                                              OrdenBroker.Lado lado, int cantidad, OrdenBroker.Tipo tipo,
                                              BigDecimal precioLimite, BigDecimal precioStop, UUID actorId) {

    public SolicitudEjecucionInternacional {
        Objects.requireNonNull(ordenId, "La orden es obligatoria");
        Objects.requireNonNull(cuentaId, "La cuenta es obligatoria");
    }
}
