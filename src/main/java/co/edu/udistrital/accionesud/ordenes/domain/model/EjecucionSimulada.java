package co.edu.udistrital.accionesud.ordenes.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Fill producido por el broker simulado internacional (SCRUM-44).
 *
 * <p>El contrato común {@code OrdenBroker.Respuesta} no transporta el identificador del fill ni
 * su hora; este registro complementa esa respuesta sin modificar el contrato compartido.</p>
 *
 * @param ordenId             orden interna a la que pertenece el fill.
 * @param idEjecucionExterna  identificador determinista y único del fill.
 * @param mercadoCodigo       LSE, TSE o ASX.
 * @param cantidad            cantidad ejecutada, siempre positiva.
 * @param precio              precio de ejecución, siempre positivo.
 * @param ejecutadaEn         hora de la ejecución simulada.
 * @param traceId             traceId de la solicitud que la originó.
 * @param mercadoAbierto      estado del mercado consultado, solo para auditoría.
 */
public record EjecucionSimulada(UUID ordenId, String idEjecucionExterna, String mercadoCodigo,
                                int cantidad, BigDecimal precio, Instant ejecutadaEn, String traceId,
                                boolean mercadoAbierto) {

    public EjecucionSimulada {
        Objects.requireNonNull(ordenId, "La orden es obligatoria");
        if (idEjecucionExterna == null || idEjecucionExterna.isBlank()) {
            throw new IllegalArgumentException("El id de ejecución es obligatorio");
        }
        if (mercadoCodigo == null || mercadoCodigo.isBlank()) {
            throw new IllegalArgumentException("El mercado es obligatorio");
        }
        if (cantidad < 1) {
            throw new IllegalArgumentException("La cantidad ejecutada debe ser al menos 1");
        }
        Objects.requireNonNull(precio, "El precio es obligatorio");
        if (precio.signum() <= 0) {
            throw new IllegalArgumentException("El precio debe ser positivo");
        }
        Objects.requireNonNull(ejecutadaEn, "La hora de ejecución es obligatoria");
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("El traceId es obligatorio");
        }
    }
}
