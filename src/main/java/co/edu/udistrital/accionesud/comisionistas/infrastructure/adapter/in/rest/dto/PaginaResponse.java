package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;

import java.util.List;
import java.util.function.Function;

public record PaginaResponse<T>(List<T> contenido, int pagina, int tamano, long totalElementos, int totalPaginas) {

    public static <D, T> PaginaResponse<T> desde(Pagina<D> p, Function<D, T> conversion) {
        return new PaginaResponse<>(p.mapear(conversion).contenido(), p.pagina(), p.tamano(), p.totalElementos(),
                p.totalPaginas());
    }
}
