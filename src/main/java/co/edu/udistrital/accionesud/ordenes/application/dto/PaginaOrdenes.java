package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.util.List;

/**
 * Página de resultados de la consulta de órdenes. {@code totalPaginas} se deriva del total de
 * elementos y del tamaño de página (al menos 1 cuando hay contenido).
 */
public record PaginaOrdenes(List<OrdenResumen> contenido, int pagina, int tamano,
                            long totalElementos, int totalPaginas) {
}
