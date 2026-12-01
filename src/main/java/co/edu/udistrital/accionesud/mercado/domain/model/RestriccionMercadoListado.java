package co.edu.udistrital.accionesud.mercado.domain.model;

import java.util.Objects;
import java.util.UUID;

/** Proyección de una restricción, incluida su baja lógica, para consultas administrativas. */
public record RestriccionMercadoListado(UUID id, String mercado, String motivo, boolean activa) {

    public RestriccionMercadoListado {
        Objects.requireNonNull(id, "El id de la restricción es obligatorio");
        mercado = Objects.requireNonNull(mercado, "El mercado es obligatorio").strip();
        motivo = Objects.requireNonNull(motivo, "El motivo es obligatorio").strip();
    }
}
