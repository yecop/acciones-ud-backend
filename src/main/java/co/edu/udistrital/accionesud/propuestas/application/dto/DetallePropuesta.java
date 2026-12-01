package co.edu.udistrital.accionesud.propuestas.application.dto;

import co.edu.udistrital.accionesud.propuestas.domain.model.EventoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.Propuesta;

import java.util.List;
import java.util.Objects;

/** Propuesta con su historial, del más antiguo al más reciente. */
public record DetallePropuesta(Propuesta propuesta, List<EventoPropuesta> historial) {

    public DetallePropuesta {
        Objects.requireNonNull(propuesta);
        historial = List.copyOf(historial);
    }
}
