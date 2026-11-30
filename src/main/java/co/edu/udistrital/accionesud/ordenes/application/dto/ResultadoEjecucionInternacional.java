package co.edu.udistrital.accionesud.ordenes.application.dto;

import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Resultado observable de una ejecución internacional simulada (SCRUM-44).
 *
 * <p>Los campos de ejecución son {@code null} cuando el broker no ejecutó la orden (por ejemplo,
 * al devolver {@code RECHAZADA}). {@code simulada} siempre es {@code true} cuando hubo ejecución.</p>
 */
public record ResultadoEjecucionInternacional(UUID ordenId, String idExterno, String idEjecucionExterna,
                                              String mercadoCodigo, OrdenBroker.Estado estado,
                                              int cantidadEjecutada, BigDecimal precioEjecucion,
                                              Instant ejecutadaEn, String traceId, String motivoRechazo,
                                              boolean simulada) {
}
