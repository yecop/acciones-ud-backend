package co.edu.udistrital.accionesud.comisionistas.application.port.out;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Asociacion;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Cliente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de comisionistas, asociaciones y estrategias (tablas de V14). */
public interface ComisionistasRepositoryPort {

    List<Comisionista> listarComisionistas();

    Optional<Comisionista> buscarComisionista(UUID comisionistaId);

    /**
     * Bloquea al inversionista hasta el fin de la transacción para serializar los cambios de su
     * asociación. {@code false} si no existe.
     */
    boolean bloquearInversionista(UUID inversionistaId);

    Optional<Asociacion> asociacionVigente(UUID inversionistaId);

    void guardarAsociacion(Asociacion asociacion);

    void finalizarAsociacion(UUID asociacionId, Instant finalizadaEn);

    Pagina<Cliente> clientesDe(UUID comisionistaId, int pagina, int tamano);

    Optional<Cliente> clienteDe(UUID comisionistaId, UUID clienteId);

    Pagina<Estrategia> estrategiasDe(UUID comisionistaId, UUID clienteId, EstadoEstrategia estado,
                                     int pagina, int tamano);

    /** Solo estrategias de relaciones vigentes del comisionista. */
    Optional<Estrategia> estrategiaDe(UUID comisionistaId, UUID estrategiaId);

    /** @throws co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaDuplicadaException si el nombre se repite. */
    void guardarEstrategia(Estrategia estrategia);

    /** @throws co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaDuplicadaException si el nombre se repite. */
    void actualizarEstrategia(Estrategia estrategia);
}
