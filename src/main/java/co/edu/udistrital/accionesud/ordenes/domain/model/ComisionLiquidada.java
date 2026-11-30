package co.edu.udistrital.accionesud.ordenes.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Comisión ya liquidada y lista para persistir y consultar en reportes (SCRUM-45).
 *
 * <p>El desglose respeta las restricciones de V14: como máximo una comisión por transacción,
 * plataforma + comisionista = total exacto y, sin comisionista, su parte es cero.</p>
 *
 * <p>Los campos {@code ordenId}, {@code liquidadaEn} y {@code traceId} pueden ser {@code null} en
 * filas heredadas de SCRUM-43, que insertaban la comisión sin esos datos. V18 los añade como
 * nullable y hace backfill de la orden. Los importes, en cambio, siempre son obligatorios y
 * exactos.</p>
 *
 * @param transaccionId     transacción confirmada a la que pertenece la comisión.
 * @param ordenId           orden que originó la transacción; {@code null} en filas heredadas.
 * @param porcentaje        porcentaje aplicado sobre el total de la transacción.
 * @param montoTotal        importe total de la comisión con escala 2.
 * @param montoPlataforma   importe retenido por la plataforma con escala 2.
 * @param montoComisionista importe del comisionista con escala 2 (cero si no hay).
 * @param comisionistaId    comisionista vigente, o {@code null} si no hay asignación.
 * @param liquidadaEn       momento en que se registró la liquidación; {@code null} si es heredada.
 * @param traceId           trazo de la solicitud; {@code null} si es heredada.
 */
public record ComisionLiquidada(UUID transaccionId, UUID ordenId, BigDecimal porcentaje,
                                BigDecimal montoTotal, BigDecimal montoPlataforma,
                                BigDecimal montoComisionista, UUID comisionistaId,
                                Instant liquidadaEn, String traceId) {

    public ComisionLiquidada {
        Objects.requireNonNull(transaccionId, "La transacción es obligatoria");
        Objects.requireNonNull(porcentaje, "El porcentaje es obligatorio");
        Objects.requireNonNull(montoTotal, "El monto total es obligatorio");
        Objects.requireNonNull(montoPlataforma, "El monto de la plataforma es obligatorio");
        Objects.requireNonNull(montoComisionista, "El monto del comisionista es obligatorio");
        validarImporte(montoTotal, "montoTotal");
        validarImporte(montoPlataforma, "montoPlataforma");
        validarImporte(montoComisionista, "montoComisionista");
        if (montoTotal.setScale(2, RoundingMode.UNNECESSARY)
                .compareTo(montoPlataforma.add(montoComisionista).setScale(2, RoundingMode.UNNECESSARY)) != 0) {
            throw new IllegalArgumentException("La plataforma y el comisionista deben sumar el total");
        }
        if (comisionistaId == null && montoComisionista.signum() != 0) {
            throw new IllegalArgumentException("Sin comisionista, su parte debe ser cero");
        }
    }

    private static void validarImporte(BigDecimal importe, String nombre) {
        if (importe.scale() > 2) {
            throw new IllegalArgumentException("El " + nombre + " debe tener escala 2");
        }
        if (importe.signum() < 0) {
            throw new IllegalArgumentException("El " + nombre + " no puede ser negativo");
        }
    }
}
