package co.edu.udistrital.accionesud.ordenes.domain.model;

import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;

import java.util.Locale;

/**
 * Lista blanca de estados de Alpaca (SCRUM-43). El texto exacto se persiste en
 * {@code orden.estado_externo}; cualquier valor futuro se degrada a {@link #UNKNOWN}.
 *
 * <p>La fuerza se usa para la guarda de monotonía: un estado final nunca se degrada por una
 * respuesta tardía del POST ni por una consulta obsoleta.</p>
 */
public enum EstadoExterno {
    NEW("new", 1, OrdenBroker.Estado.ACEPTADA, false, false),
    ACCEPTED("accepted", 2, OrdenBroker.Estado.ACEPTADA, false, true),
    PARTIALLY_FILLED("partially_filled", 4, OrdenBroker.Estado.PARCIALMENTE_EJECUTADA, false, true),
    FILLED("filled", 11, OrdenBroker.Estado.EJECUTADA, true, true),
    CANCELED("canceled", 5, OrdenBroker.Estado.CANCELADA, true, true),
    REJECTED("rejected", 6, OrdenBroker.Estado.RECHAZADA, true, false),
    EXPIRED("expired", 7, OrdenBroker.Estado.EXPIRADA, true, false),
    PENDING_CANCEL("pending_cancel", 4, OrdenBroker.Estado.ACEPTADA, false, true),
    STOPPED("stopped", 10, OrdenBroker.Estado.CANCELADA, true, true),
    UNKNOWN("unknown", 8, OrdenBroker.Estado.ACEPTADA, false, false);

    private final String valor;
    private final int estadoInterno;
    private final OrdenBroker.Estado estadoBroker;
    private final boolean terminal;
    private final boolean enviadaAMercado;

    EstadoExterno(String valor, int estadoInterno, OrdenBroker.Estado estadoBroker,
                  boolean terminal, boolean enviadaAMercado) {
        this.valor = valor;
        this.estadoInterno = estadoInterno;
        this.estadoBroker = estadoBroker;
        this.terminal = terminal;
        this.enviadaAMercado = enviadaAMercado;
    }

    public String valor() {
        return valor;
    }

    /** Id del catálogo {@code estado_orden} (V6 más EJECUTADA=11 de V15). */
    public int estadoInterno() {
        return estadoInterno;
    }

    public OrdenBroker.Estado estadoBroker() {
        return estadoBroker;
    }

    public boolean terminal() {
        return terminal;
    }

    /** [C12-MAYOR] Solo estos estados escriben {@code enviada_a_mercado_en}. */
    public boolean implicaEnvioAMercado() {
        return enviadaAMercado;
    }

    public boolean tieneEjecucion() {
        return this == PARTIALLY_FILLED || this == FILLED;
    }

    /** Fuerza para la guarda de monotonía: nunca se permite retroceder. */
    public int fuerza() {
        return switch (this) {
            case FILLED, CANCELED, REJECTED, EXPIRED, STOPPED -> 5;
            case PARTIALLY_FILLED -> 4;
            case ACCEPTED, PENDING_CANCEL -> 3;
            case NEW -> 2;
            case UNKNOWN -> 1;
        };
    }

    public static EstadoExterno desde(String valor) {
        if (valor == null || valor.isBlank()) {
            return UNKNOWN;
        }
        String normalizado = valor.trim().toLowerCase(Locale.ROOT);
        for (EstadoExterno estado : values()) {
            if (estado.valor.equals(normalizado)) {
                return estado;
            }
        }
        return UNKNOWN;
    }
}
