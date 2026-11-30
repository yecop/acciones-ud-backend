package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal;

import java.util.List;

/**
 * [C4-CRÍTICO] Origen de los fills reales: {@code GET /v2/orders/{id}/fills}. No forma parte del
 * contrato {@code BrokerOrdenesPort}, así que ese puerto no cambia.
 */
public interface ProveedorFillsPort {

    /** Fills informados por el broker; nunca se sintetizan a partir de {@code filled_qty}. */
    List<FillReal> consultarFills(String idExterno);
}
