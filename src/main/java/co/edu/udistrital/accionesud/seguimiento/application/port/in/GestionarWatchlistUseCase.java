package co.edu.udistrital.accionesud.seguimiento.application.port.in;

import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;

import java.util.List;
import java.util.UUID;

/** Watchlist del inversionista premium (SCRUM-55). Todas las operaciones exigen premium. */
public interface GestionarWatchlistUseCase {

    /** Activos y eliminados, del más reciente al más antiguo. */
    List<ElementoWatchlist> listarWatchlist(UUID inversionistaId);

    ElementoWatchlist agregar(UUID inversionistaId, String ticker);

    /** Elimina ({@code false}) o reactiva ({@code true}) sin borrar el registro. */
    ElementoWatchlist cambiarEstadoElemento(UUID inversionistaId, String ticker, boolean activa);
}
