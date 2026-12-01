package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.util.List;

/**
 * Detalle de una orden: su resumen más el historial de estados. Las ejecuciones se exponen
 * como colección (hoy vacía) para respetar el contrato del frontend sin anticipar funcionalidad.
 */
public record OrdenDetalle(OrdenResumen resumen, List<EntradaHistorialOrden> historial) {
}
