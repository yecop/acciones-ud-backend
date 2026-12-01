package co.edu.udistrital.accionesud.ordenes.application.dto;

import java.util.List;

public record PaginaOrdenes<T>(List<T> contenido, int pagina, int tamano, long totalElementos,
                               int totalPaginas) { }
