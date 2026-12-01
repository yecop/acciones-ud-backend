package co.edu.udistrital.accionesud.seguimiento.domain.model;

import java.time.Instant;
import java.util.Objects;

/** Acción en la watchlist del inversionista; eliminada si {@code activa} es falso. */
public record ElementoWatchlist(String ticker, String nombre, boolean activa, Instant agregadoEn, String moneda) {

    public ElementoWatchlist conMoneda(String valor) {
        return new ElementoWatchlist(ticker, nombre, activa, agregadoEn, valor);
    }

    public ElementoWatchlist {
        Objects.requireNonNull(ticker);
        Objects.requireNonNull(agregadoEn);
    }
}
