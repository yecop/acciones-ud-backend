package co.edu.udistrital.accionesud.administracion.application.port.in;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudRolUsuario;
import co.edu.udistrital.accionesud.administracion.application.dto.UsuarioConRol;
import co.edu.udistrital.accionesud.administracion.domain.model.Rol;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministradoResumen;

import java.util.List;
import java.util.UUID;

/** Asignación de roles del catálogo a usuarios (solo ADMIN). */
public interface AdministrarRolesUseCase {

    List<Rol> listarRoles();

    List<UsuarioAdministradoResumen> listarUsuarios();

    UsuarioConRol cambiarRol(UUID usuarioId, SolicitudRolUsuario solicitud, UUID actorId);
}
