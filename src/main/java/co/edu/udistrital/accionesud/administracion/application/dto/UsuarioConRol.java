package co.edu.udistrital.accionesud.administracion.application.dto;

import java.util.UUID;

/** Resultado de asignar un rol a un usuario. */
public record UsuarioConRol(UUID usuarioId, String rol) {
}
