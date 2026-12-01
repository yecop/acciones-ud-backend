package co.edu.udistrital.accionesud.administracion.domain.model;

import java.util.Objects;
import java.util.UUID;

/** Proyección de lectura de un usuario para el listado de administración. */
public record UsuarioAdministradoResumen(UUID id, String nombre, String rol, boolean certificado) {

    public UsuarioAdministradoResumen {
        Objects.requireNonNull(id, "El id del usuario es obligatorio");
        nombre = nombre == null ? "" : nombre.strip();
        rol = rol == null ? "" : rol.strip();
    }
}
