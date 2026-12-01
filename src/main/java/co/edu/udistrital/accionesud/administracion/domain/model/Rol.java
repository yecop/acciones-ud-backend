package co.edu.udistrital.accionesud.administracion.domain.model;

import java.util.Locale;
import java.util.Objects;

/** Rol del catálogo {@code rol}; el nombre se normaliza a mayúsculas. */
public record Rol(short id, String nombre) {

    public Rol {
        Objects.requireNonNull(nombre, "El nombre del rol es obligatorio");
        nombre = nombre.strip().toUpperCase(Locale.ROOT);
        if (nombre.isEmpty()) {
            throw new IllegalArgumentException("El nombre del rol es obligatorio");
        }
    }
}
