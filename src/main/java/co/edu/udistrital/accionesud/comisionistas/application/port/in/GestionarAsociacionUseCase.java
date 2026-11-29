package co.edu.udistrital.accionesud.comisionistas.application.port.in;

import co.edu.udistrital.accionesud.comisionistas.domain.model.AsociacionVigente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** El inversionista elige, cambia o deja a su comisionista (SCRUM-52). */
public interface GestionarAsociacionUseCase {

    /** Comisionistas que hoy se pueden asignar: activos y con certificación vigente. */
    List<Comisionista> listarDisponibles();

    Optional<AsociacionVigente> consultar(UUID inversionistaId);

    /**
     * Asigna el comisionista. Si ya había otro, finaliza esa relación y crea la nueva en la misma
     * transacción. Repetir con el comisionista vigente no cambia nada.
     */
    AsociacionVigente asociar(UUID inversionistaId, UUID comisionistaId);

    /** Finaliza la relación vigente; {@code false} si no había ninguna. */
    boolean finalizar(UUID inversionistaId);
}
