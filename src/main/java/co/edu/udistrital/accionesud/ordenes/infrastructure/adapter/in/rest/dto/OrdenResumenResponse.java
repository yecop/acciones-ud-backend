package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.util.MoneyFormatter;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import java.math.BigDecimal;

/**
 * Respuesta JSON de cada orden en GET /api/v1/ordenes. Los montos se exponen como texto con
 * 2 decimales; {@code precioLimite} y {@code precioStop} pueden ser nulos.
 */
public class OrdenResumenResponse {

    private final String id;
    private final String ticker;
    private final String lado;
    private final String tipo;
    private final int cantidad;
    private final String precioLimite;
    private final String precioStop;
    private final String precioReferencia;
    private final String totalTransaccion;
    private final String estado;
    private final boolean encolada;
    private final String creadaEn;
    private final String actualizadaEn;

    public OrdenResumenResponse(String id, String ticker, String lado, String tipo, int cantidad,
                                String precioLimite, String precioStop, String precioReferencia,
                                String totalTransaccion, String estado, boolean encolada,
                                String creadaEn, String actualizadaEn) {
        this.id = id;
        this.ticker = ticker;
        this.lado = lado;
        this.tipo = tipo;
        this.cantidad = cantidad;
        this.precioLimite = precioLimite;
        this.precioStop = precioStop;
        this.precioReferencia = precioReferencia;
        this.totalTransaccion = totalTransaccion;
        this.estado = estado;
        this.encolada = encolada;
        this.creadaEn = creadaEn;
        this.actualizadaEn = actualizadaEn;
    }

    public static OrdenResumenResponse desde(OrdenResumen orden) {
        return new OrdenResumenResponse(
                orden.id().toString(),
                orden.ticker(),
                orden.lado().name(),
                orden.tipo(),
                orden.cantidad(),
                orden.precioLimite() == null ? null : MoneyFormatter.format(orden.precioLimite()),
                orden.precioStop() == null ? null : MoneyFormatter.format(orden.precioStop()),
                MoneyFormatter.format(orden.precioReferencia()),
                MoneyFormatter.format(totalTransaccion(orden)),
                orden.estado(),
                orden.encolada(),
                orden.creadaEn() == null ? null : orden.creadaEn().toString(),
                orden.actualizadaEn() == null ? null : orden.actualizadaEn().toString());
    }

    /**
     * Total de la transacción: el monto reservado cuando existe (compras), o bien cantidad por
     * precio de referencia como aproximación para ventas y órdenes sin reserva.
     */
    private static BigDecimal totalTransaccion(OrdenResumen orden) {
        if (orden.montoReservado() != null && orden.montoReservado().signum() > 0) {
            return orden.montoReservado();
        }
        BigDecimal referencia = orden.precioReferencia() == null ? BigDecimal.ZERO : orden.precioReferencia();
        return referencia.multiply(BigDecimal.valueOf(orden.cantidad()));
    }

    public String getId() { return id; }
    public String getTicker() { return ticker; }
    public String getLado() { return lado; }
    public String getTipo() { return tipo; }
    public int getCantidad() { return cantidad; }
    public String getPrecioLimite() { return precioLimite; }
    public String getPrecioStop() { return precioStop; }
    public String getPrecioReferencia() { return precioReferencia; }
    public String getTotalTransaccion() { return totalTransaccion; }
    public String getEstado() { return estado; }
    public boolean isEncolada() { return encolada; }
    public String getCreadaEn() { return creadaEn; }
    public String getActualizadaEn() { return actualizadaEn; }
}
