package co.edu.udistrital.accionesud.ordenes.application.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.util.UUID;

/** Datos mínimos de una orden pendiente que espera una condición de precio. */
public record OrdenCondicionalPendiente(UUID id, String ticker, LadoOrden lado,
                                        TipoOrden tipo, BigDecimal precioStop) { }
