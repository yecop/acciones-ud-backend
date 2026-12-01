package co.edu.udistrital.accionesud.administracion.domain.model;

import java.util.Objects;
import java.util.UUID;

/** Usuario visto por la administración: rol actual y estado de la cuenta. */
public record UsuarioAdministrado(UUID id, String rol, String estado) {

    public static final String ESTADO_ACTIVO = "ACTIVO";

    public UsuarioAdministrado {
        Objects.requireNonNull(id, "El id del usuario es obligatorio");
        rol = rol == null ? "" : rol.strip();
        estado = estado == null ? "" : estado.strip();
    }

    public boolean activo() {
        return ESTADO_ACTIVO.equalsIgnoreCase(estado);
    }

    public boolean tieneRol(String nombre) {
        return rol.equalsIgnoreCase(nombre == null ? "" : nombre.strip());
    }
}
