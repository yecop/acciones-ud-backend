package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;
import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Solicitudes y respuestas de la watchlist y las alertas (SCRUM-55). */
public final class SeguimientoDtos {

    private SeguimientoDtos() {
    }

    public record AgregarElementoRequest(@NotBlank @Size(max = 12) String ticker) {
    }

    /** {@code activa=false} elimina; {@code true} reactiva. */
    public record CambiarEstadoRequest(@NotNull Boolean activa) {
    }

    public record CrearAlertaRequest(@NotBlank @Size(max = 12) String ticker,
                                     @NotNull CondicionAlerta condicion,
                                     @NotNull BigDecimal precioObjetivo) {
    }

    /** {@code id} es el ticker: identifica el elemento dentro de la watchlist del usuario. */
    public record ElementoResponse(String id, String ticker, String nombre, String moneda, boolean activa,
                                   Instant agregadoEn) {
        public static ElementoResponse desde(ElementoWatchlist e) {
            return new ElementoResponse(e.ticker(), e.ticker(), e.nombre(), e.moneda(), e.activa(), e.agregadoEn());
        }
    }

    public record AlertaResponse(UUID id, String ticker, String moneda, CondicionAlerta condicion,
                                 String precioObjetivo, boolean activa, Instant creadaEn, Instant ultimaActivacionEn) {
        public static AlertaResponse desde(AlertaPrecio a) {
            return new AlertaResponse(a.id(), a.ticker(), a.moneda(), a.condicion(), a.umbral().toPlainString(),
                    a.activa(), a.creadaEn(), a.ultimaActivacionEn());
        }
    }
}
