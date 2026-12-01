package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.util.MoneyFormatter;
import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;

/**
 * Respuesta JSON de una entrada del historial de estados de una orden. {@code actor} describe
 * quién produjo el cambio: USUARIO con su id, o SISTEMA cuando no hay autor registrado.
 */
public class EntradaHistorialResponse {

    /** Actor que originó el cambio de estado. */
    public static class ActorResponse {
        private final String tipo;
        private final String id;

        public ActorResponse(String tipo, String id) {
            this.tipo = tipo;
            this.id = id;
        }

        public String getTipo() { return tipo; }
        public String getId() { return id; }
    }

    private final String estado;
    private final String fecha;
    private final ActorResponse actor;
    private final String motivo;
    private final String precioReferencia;
    private final String bid;
    private final String ask;
    private final String traceId;

    public EntradaHistorialResponse(String estado, String fecha, ActorResponse actor, String motivo,
                                    String precioReferencia, String bid, String ask, String traceId) {
        this.estado = estado;
        this.fecha = fecha;
        this.actor = actor;
        this.motivo = motivo;
        this.precioReferencia = precioReferencia;
        this.bid = bid;
        this.ask = ask;
        this.traceId = traceId;
    }

    public static EntradaHistorialResponse desde(EntradaHistorialOrden entrada) {
        ActorResponse actor = entrada.cambiadoPorId() == null
                ? new ActorResponse("SISTEMA", null)
                : new ActorResponse("USUARIO", entrada.cambiadoPorId().toString());
        return new EntradaHistorialResponse(
                entrada.estado(),
                entrada.fecha() == null ? null : entrada.fecha().toString(),
                actor,
                entrada.motivo(),
                MoneyFormatter.format(entrada.precioReferencia()),
                entrada.bid() == null ? null : MoneyFormatter.format(entrada.bid()),
                entrada.ask() == null ? null : MoneyFormatter.format(entrada.ask()),
                entrada.traceId());
    }

    public String getEstado() { return estado; }
    public String getFecha() { return fecha; }
    public ActorResponse getActor() { return actor; }
    public String getMotivo() { return motivo; }
    public String getPrecioReferencia() { return precioReferencia; }
    public String getBid() { return bid; }
    public String getAsk() { return ask; }
    public String getTraceId() { return traceId; }
}
