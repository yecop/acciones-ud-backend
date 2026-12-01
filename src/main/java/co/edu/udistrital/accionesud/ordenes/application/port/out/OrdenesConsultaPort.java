package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de salida de lectura y cancelación de órdenes. Se separa de {@link OrdenesPort}
 * (que persiste la creación) para no alterar su contrato; ambos los implementa el mismo adaptador.
 */
public interface OrdenesConsultaPort {

    /** Lista paginada de órdenes del inversionista con los filtros indicados. */
    PaginaOrdenes listar(UUID inversionistaId, FiltroOrdenes filtro);

    /** Busca una orden del inversionista por id. Vacío si no existe o no es suya. */
    Optional<OrdenResumen> buscarPorId(UUID inversionistaId, UUID ordenId);

    /** Historial de estados de la orden, ordenado por fecha ascendente. */
    List<EntradaHistorialOrden> historial(UUID inversionistaId, UUID ordenId);

    /**
     * Cancela la orden: cambia su estado a CANCELADA, registra el historial y libera fondos
     * (COMPRA) o acciones (VENTA) reservados, todo en una transacción. Falla si no existe,
     * no es del inversionista o su estado no es cancelable.
     *
     * @return el resumen de la orden ya cancelada.
     */
    OrdenResumen cancelar(UUID inversionistaId, UUID actorId, UUID ordenId, String traceId);
}
