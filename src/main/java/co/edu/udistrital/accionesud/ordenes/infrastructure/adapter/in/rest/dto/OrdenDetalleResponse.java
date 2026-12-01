package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import java.util.List;

/**
 * Respuesta JSON del detalle de una orden: el resumen más el historial de estados y la lista
 * de ejecuciones (hoy vacía, reservada para cuando el motor registre fills).
 */
public class OrdenDetalleResponse {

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
    private final List<EntradaHistorialResponse> historial;
    private final List<Object> ejecuciones;

    public OrdenDetalleResponse(OrdenResumenResponse resumen, List<EntradaHistorialResponse> historial,
                                List<Object> ejecuciones) {
        this.id = resumen.getId();
        this.ticker = resumen.getTicker();
        this.lado = resumen.getLado();
        this.tipo = resumen.getTipo();
        this.cantidad = resumen.getCantidad();
        this.precioLimite = resumen.getPrecioLimite();
        this.precioStop = resumen.getPrecioStop();
        this.precioReferencia = resumen.getPrecioReferencia();
        this.totalTransaccion = resumen.getTotalTransaccion();
        this.estado = resumen.getEstado();
        this.encolada = resumen.isEncolada();
        this.creadaEn = resumen.getCreadaEn();
        this.actualizadaEn = resumen.getActualizadaEn();
        this.historial = historial;
        this.ejecuciones = ejecuciones;
    }

    public static OrdenDetalleResponse desde(OrdenDetalle detalle) {
        List<EntradaHistorialResponse> historial = detalle.historial().stream()
                .map(EntradaHistorialResponse::desde)
                .toList();
        return new OrdenDetalleResponse(OrdenResumenResponse.desde(detalle.resumen()), historial, List.of());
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
    public List<EntradaHistorialResponse> getHistorial() { return historial; }
    public List<Object> getEjecuciones() { return ejecuciones; }
}
