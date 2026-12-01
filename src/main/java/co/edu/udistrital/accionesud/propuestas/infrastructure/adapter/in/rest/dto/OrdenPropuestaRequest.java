package co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaOrdenPropuesta;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;

import java.math.BigDecimal;

public record OrdenPropuestaRequest(String ticker, LadoOrden lado, TipoOrden tipo, Integer cantidad,
                                    BigDecimal precioLimite) {

    public NuevaOrdenPropuesta aSolicitud() {
        return new NuevaOrdenPropuesta(ticker, lado, tipo, cantidad, precioLimite);
    }
}
