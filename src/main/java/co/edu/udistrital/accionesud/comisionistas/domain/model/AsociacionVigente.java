package co.edu.udistrital.accionesud.comisionistas.domain.model;

import java.util.Objects;

/** Asociación vigente junto con los datos públicos de su comisionista. */
public record AsociacionVigente(Asociacion asociacion, Comisionista comisionista) {

    public AsociacionVigente {
        Objects.requireNonNull(asociacion);
        Objects.requireNonNull(comisionista);
    }
}
