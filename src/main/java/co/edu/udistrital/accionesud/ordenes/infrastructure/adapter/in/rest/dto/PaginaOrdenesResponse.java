package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import java.util.List;

/**
 * Respuesta JSON de la lista paginada de órdenes (GET /api/v1/ordenes), con el contenido y los
 * metadatos de paginación que espera el frontend.
 */
public class PaginaOrdenesResponse {

    private final List<OrdenResumenResponse> contenido;
    private final int pagina;
    private final int tamano;
    private final long totalElementos;
    private final int totalPaginas;

    public PaginaOrdenesResponse(List<OrdenResumenResponse> contenido, int pagina, int tamano,
                                 long totalElementos, int totalPaginas) {
        this.contenido = contenido;
        this.pagina = pagina;
        this.tamano = tamano;
        this.totalElementos = totalElementos;
        this.totalPaginas = totalPaginas;
    }

    public static PaginaOrdenesResponse desde(PaginaOrdenes pagina) {
        List<OrdenResumenResponse> contenido = pagina.contenido().stream()
                .map(OrdenResumenResponse::desde)
                .toList();
        return new PaginaOrdenesResponse(contenido, pagina.pagina(), pagina.tamano(),
                pagina.totalElementos(), pagina.totalPaginas());
    }

    public List<OrdenResumenResponse> getContenido() { return contenido; }
    public int getPagina() { return pagina; }
    public int getTamano() { return tamano; }
    public long getTotalElementos() { return totalElementos; }
    public int getTotalPaginas() { return totalPaginas; }
}
