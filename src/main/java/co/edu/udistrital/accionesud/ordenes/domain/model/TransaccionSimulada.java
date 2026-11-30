package co.edu.udistrital.accionesud.ordenes.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Transacción consolidada de una ejecución internacional simulada (SCRUM-44).
 *
 * <p>El campo {@code simulada} viaja en el modelo para que ningún consumidor pueda confundirla con
 * una transacción real; el repositorio JDBC lo persiste explícitamente como {@code TRUE}.</p>
 */
public record TransaccionSimulada(UUID id, UUID ordenId, int cantidad, BigDecimal precio,
                                  Instant ejecutadaEn, String referenciaExterna, String traceId,
                                  boolean simulada) {

    public TransaccionSimulada {
        Objects.requireNonNull(id, "El id de la transacción es obligatorio");
        Objects.requireNonNull(ordenId, "La orden es obligatoria");
        if (cantidad < 1) {
            throw new IllegalArgumentException("La cantidad ejecutada debe ser al menos 1");
        }
        Objects.requireNonNull(precio, "El precio es obligatorio");
        if (precio.signum() <= 0) {
            throw new IllegalArgumentException("El precio debe ser positivo");
        }
        Objects.requireNonNull(ejecutadaEn, "La hora de ejecución es obligatoria");
        if (referenciaExterna == null || referenciaExterna.isBlank()) {
            throw new IllegalArgumentException("La referencia externa es obligatoria");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("El traceId es obligatorio");
        }
        if (!simulada) {
            throw new IllegalArgumentException("SCRUM-44 solo produce transacciones simuladas");
        }
    }
}
