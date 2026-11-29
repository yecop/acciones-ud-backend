package co.edu.udistrital.accionesud.seguimiento.domain.model;

import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Alerta de precio. Se dispara una sola vez: al cumplirse queda inactiva y el inversionista la
 * reactiva si quiere volver a recibirla. Así un precio que se mantiene sobre el umbral no genera
 * avisos repetidos.
 */
public record AlertaPrecio(UUID id, UUID inversionistaId, String ticker, CondicionAlerta condicion, BigDecimal umbral,
                           boolean activa, Instant creadaEn, Instant ultimaActivacionEn, String moneda) {

    public AlertaPrecio {
        Objects.requireNonNull(id);
        Objects.requireNonNull(inversionistaId);
        Objects.requireNonNull(ticker);
        Objects.requireNonNull(creadaEn);
        if (condicion == null) {
            throw new ValidacionException("condicion", "debe ser POR_ENCIMA o POR_DEBAJO");
        }
        umbral = umbralValido(umbral);
    }

    public static AlertaPrecio nueva(UUID inversionistaId, String ticker, CondicionAlerta condicion, BigDecimal umbral,
                                     Instant ahora) {
        return new AlertaPrecio(UUID.randomUUID(), inversionistaId, ticker, condicion, umbral, true, ahora, null, null);
    }

    public AlertaPrecio conMoneda(String valor) {
        return new AlertaPrecio(id, inversionistaId, ticker, condicion, umbral, activa, creadaEn, ultimaActivacionEn,
                valor);
    }

    public boolean seCumpleCon(BigDecimal precio) {
        return activa && condicion.seCumple(precio, umbral);
    }

    /** Cabe en {@code NUMERIC(18,4)} y es positivo. */
    public static BigDecimal umbralValido(BigDecimal valor) {
        if (valor == null || valor.signum() <= 0) {
            throw new ValidacionException("precioObjetivo", "debe ser un precio mayor que 0");
        }
        BigDecimal limpio = valor.stripTrailingZeros();
        if (limpio.scale() > 4 || limpio.precision() - limpio.scale() > 14) {
            throw new ValidacionException("precioObjetivo", "admite hasta 14 enteros y 4 decimales");
        }
        return limpio.scale() < 2 ? limpio.setScale(2) : limpio;
    }
}
