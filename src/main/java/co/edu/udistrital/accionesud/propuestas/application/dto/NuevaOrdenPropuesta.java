package co.edu.udistrital.accionesud.propuestas.application.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;

import java.math.BigDecimal;

/** Una orden tal como la envía el comisionista; el servicio la valida. */
public record NuevaOrdenPropuesta(String ticker, LadoOrden lado, TipoOrden tipo, Integer cantidad,
                                  BigDecimal precioLimite) { }
