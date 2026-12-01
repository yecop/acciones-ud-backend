package co.edu.udistrital.accionesud.ordenes.application.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import java.time.Instant;

/**
 * Criterios opcionales para la consulta paginada de órdenes. Un campo nulo significa
 * «sin filtrar por este atributo». La paginación se expresa con página (base 0) y tamaño.
 */
public record FiltroOrdenes(String estado, String ticker, LadoOrden lado, Instant desde,
                            Instant hasta, int pagina, int tamano) {
}
