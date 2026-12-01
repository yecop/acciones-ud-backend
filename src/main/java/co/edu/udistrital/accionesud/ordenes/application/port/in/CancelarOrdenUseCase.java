package co.edu.udistrital.accionesud.ordenes.application.port.in;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import java.util.UUID;

/**
 * Puerto de entrada para la cancelación de una orden. Solo cancela órdenes en estado
 * cancelable y libera los fondos o acciones reservados; devuelve el detalle ya actualizado.
 */
public interface CancelarOrdenUseCase {

    OrdenDetalle cancelar(UUID inversionistaId, UUID actorId, UUID ordenId);
}
