package co.edu.udistrital.accionesud.mercado.domain.port.out;

import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Puerto de salida para la configuración administrable de mercados.
 *
 * <p>La lectura sigue siendo responsabilidad de {@link MercadoCatalogoPort}; este puerto solo
 * escribe. Cada adaptador debe hacer visible el cambio en la siguiente lectura del catálogo.</p>
 */
public interface ConfiguracionMercadoRepositoryPort {

    void actualizarHorario(CodigoMercado codigo, String zonaHoraria,
                           LocalTime apertura, LocalTime cierre);

    void agregarFeriado(CodigoMercado codigo, LocalDate fecha, String descripcion);

    /** @return {@code true} si existía la fila y se eliminó. */
    boolean eliminarFeriado(CodigoMercado codigo, LocalDate fecha);

    UUID agregarRestriccion(CodigoMercado codigo, String motivo,
                            Instant iniciaEn, Instant terminaEn);

    /**
     * Da de baja la restricción conservando el histórico.
     *
     * @return {@code true} si la restricción pertenecía al mercado y existe (aunque ya estuviera dada de baja).
     */
    boolean desactivarRestriccion(CodigoMercado codigo, UUID id);
}
