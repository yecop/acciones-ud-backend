package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CancelarOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesConsultaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import java.util.Objects;
import java.util.UUID;

/**
 * Cancela una orden en una unidad transaccional: el puerto cambia el estado, registra el
 * historial y libera la reserva; luego se devuelve el detalle actualizado con su historial.
 */
public class CancelarOrdenService implements CancelarOrdenUseCase {

    private final OrdenesConsultaPort ordenes;
    private final TransaccionPort transaccion;
    private final TrazabilidadPort trazabilidad;

    public CancelarOrdenService(OrdenesConsultaPort ordenes, TransaccionPort transaccion,
                                TrazabilidadPort trazabilidad) {
        this.ordenes = Objects.requireNonNull(ordenes);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
    }

    @Override
    public OrdenDetalle cancelar(UUID inversionistaId, UUID actorId, UUID ordenId) {
        return transaccion.enTransaccion(() -> {
            OrdenResumen cancelada = ordenes.cancelar(inversionistaId, actorId, ordenId,
                    trazabilidad.traceIdActual());
            return new OrdenDetalle(cancelada, ordenes.historial(inversionistaId, ordenId));
        });
    }
}
