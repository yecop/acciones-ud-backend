package co.edu.udistrital.accionesud.ordenes.application.port.in;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.util.UUID;

public interface CrearOrdenUseCase {
    OrdenCreada crear(UUID inversionistaId, UUID actorId, String ticker, LadoOrden lado,
                      UUID comisionistaId, TipoOrden tipo, int cantidad, BigDecimal precioLimite,
                      BigDecimal precioStop, String claveIdempotencia, boolean tieneComisionista,
                      boolean confirmarEncolamiento);
}
