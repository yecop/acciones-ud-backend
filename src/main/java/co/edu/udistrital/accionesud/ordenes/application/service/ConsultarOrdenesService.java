package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ConsultarOrdenesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesConsultaPort;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Consulta de lectura de órdenes: delega en el puerto de persistencia y arma el detalle. */
public class ConsultarOrdenesService implements ConsultarOrdenesUseCase {

    private final OrdenesConsultaPort ordenes;

    public ConsultarOrdenesService(OrdenesConsultaPort ordenes) {
        this.ordenes = Objects.requireNonNull(ordenes);
    }

    @Override
    public PaginaOrdenes listar(UUID inversionistaId, FiltroOrdenes filtro) {
        return ordenes.listar(inversionistaId, filtro);
    }

    @Override
    public OrdenDetalle detalle(UUID inversionistaId, UUID ordenId) {
        OrdenResumen resumen = ordenes.buscarPorId(inversionistaId, ordenId)
                .orElseThrow(() -> new OrdenNoEncontradaException(ordenId));
        return new OrdenDetalle(resumen, ordenes.historial(inversionistaId, ordenId));
    }

    @Override
    public List<EntradaHistorialOrden> historial(UUID inversionistaId, UUID ordenId) {
        ordenes.buscarPorId(inversionistaId, ordenId)
                .orElseThrow(() -> new OrdenNoEncontradaException(ordenId));
        return ordenes.historial(inversionistaId, ordenId);
    }
}
