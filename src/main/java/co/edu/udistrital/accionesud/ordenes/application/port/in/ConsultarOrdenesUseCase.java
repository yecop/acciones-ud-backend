package co.edu.udistrital.accionesud.ordenes.application.port.in;

import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import java.util.List;
import java.util.UUID;

/**
 * Puerto de entrada para la consulta de órdenes del inversionista o comisionista autenticado
 * (lista paginada, detalle e historial de estados).
 */
public interface ConsultarOrdenesUseCase {

    /** Lista paginada de órdenes del inversionista, aplicando los filtros opcionales. */
    PaginaOrdenes listar(UUID inversionistaId, FiltroOrdenes filtro);

    /** Detalle de una orden del inversionista; falla si no existe o no es suya. */
    OrdenDetalle detalle(UUID inversionistaId, UUID ordenId);

    /** Historial de estados de una orden del inversionista, ordenado por fecha ascendente. */
    List<co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden> historial(
            UUID inversionistaId, UUID ordenId);
}
