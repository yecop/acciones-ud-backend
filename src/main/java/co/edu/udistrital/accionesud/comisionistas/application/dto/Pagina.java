package co.edu.udistrital.accionesud.comisionistas.application.dto;

import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.util.List;
import java.util.function.Function;

/** Página de resultados con el mismo formato que el resto de la API. */
public record Pagina<T>(List<T> contenido, int pagina, int tamano, long totalElementos, int totalPaginas) {

    public static final int TAMANO_MAXIMO = 100;

    public Pagina {
        contenido = List.copyOf(contenido);
    }

    public static <T> Pagina<T> de(List<T> contenido, int pagina, int tamano, long total) {
        int paginas = total == 0 ? 0 : (int) ((total + tamano - 1) / tamano);
        return new Pagina<>(contenido, pagina, tamano, total, paginas);
    }

    public <R> Pagina<R> mapear(Function<T, R> conversion) {
        return new Pagina<>(contenido.stream().map(conversion).toList(), pagina, tamano, totalElementos,
                totalPaginas);
    }

    public static void validar(int pagina, int tamano) {
        if (pagina < 0) {
            throw new ValidacionException("pagina", "no puede ser negativa");
        }
        if (tamano < 1 || tamano > TAMANO_MAXIMO) {
            throw new ValidacionException("tamano", "debe estar entre 1 y " + TAMANO_MAXIMO);
        }
    }
}
