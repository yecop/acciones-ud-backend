package co.edu.udistrital.accionesud.ordenes.application.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Datos disponibles al confirmar la ejecución para liquidar su comisión (SCRUM-45).
 *
 * <p>El inversionista y el comisionista no viajan en la solicitud: se leen de la orden para que un
 * cambio posterior de asignación no altere el reparto.</p>
 *
 * @param transaccionId transacción real creada por el flujo de ejecución.
 * @param ordenId       orden confirmada.
 * @param cantidad      cantidad realmente ejecutada.
 * @param precio        precio realmente ejecutado.
 * @param lado          lado de la orden, necesario para el cálculo heredado de SCRUM-37.
 * @param ejecutadaEn   hora de la ejecución confirmada.
 * @param simulada      {@code true} si la ejecución fue simulada; SCRUM-45 la rechaza.
 * @param actorId       usuario que confirma; {@code null} si lo hace el sistema.
 */
public record SolicitudLiquidacionComision(UUID transaccionId, UUID ordenId,
                                           int cantidad, BigDecimal precio, LadoOrden lado,
                                           Instant ejecutadaEn, boolean simulada, UUID actorId) {

    public SolicitudLiquidacionComision {
        Objects.requireNonNull(transaccionId, "La transacción es obligatoria");
        Objects.requireNonNull(ordenId, "La orden es obligatoria");
    }
}
