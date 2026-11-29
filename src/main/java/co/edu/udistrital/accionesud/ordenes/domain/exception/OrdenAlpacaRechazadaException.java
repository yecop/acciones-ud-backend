package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

import java.util.Objects;

/**
 * Rechazo terminal de Alpaca (validación de payload o estado {@code rejected}). No se reintentan.
 * El motivo ya viene sanitizado y recortado por el adaptador.
 */
public class OrdenAlpacaRechazadaException extends DomainException {

    public static final String CODIGO = "ORDEN_RECHAZADA";

    private final String motivo;

    public OrdenAlpacaRechazadaException(String motivo) {
        super(CODIGO, "Alpaca rechazó la orden");
        this.motivo = Objects.requireNonNullElse(motivo, "(detalle no disponible)");
    }

    public String motivo() {
        return motivo;
    }
}
