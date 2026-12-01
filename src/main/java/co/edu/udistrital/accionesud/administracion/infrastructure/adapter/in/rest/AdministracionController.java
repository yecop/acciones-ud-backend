package co.edu.udistrital.accionesud.administracion.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudCertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudParametroSistema;
import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudRolUsuario;
import co.edu.udistrital.accionesud.administracion.application.dto.UsuarioConRol;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarCertificacionesUseCase;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarParametrosUseCase;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarRolesUseCase;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;
import co.edu.udistrital.accionesud.administracion.domain.model.Rol;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministradoResumen;
import co.edu.udistrital.accionesud.administracion.infrastructure.adapter.in.rest.dto.CertificacionComisionistaRequest;
import co.edu.udistrital.accionesud.administracion.infrastructure.adapter.in.rest.dto.ParametroSistemaRequest;
import co.edu.udistrital.accionesud.administracion.infrastructure.adapter.in.rest.dto.RolUsuarioRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Administración de roles, certificaciones de comisionistas y parámetros de negocio.
 *
 * <p>Bajo {@code /api/v1/admin/**}, que {@code SecurityConfig} restringe a {@code ADMIN};
 * {@code @PreAuthorize} repite la barrera por método. El actor del JWT y el {@code traceId} de la
 * solicitud quedan en la auditoría de cada cambio.</p>
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Administración", description = "Roles, certificaciones y parámetros (solo ADMIN)")
public class AdministracionController {

    private final AdministrarRolesUseCase roles;
    private final AdministrarCertificacionesUseCase certificaciones;
    private final AdministrarParametrosUseCase parametros;

    public AdministracionController(AdministrarRolesUseCase roles,
                                    AdministrarCertificacionesUseCase certificaciones,
                                    AdministrarParametrosUseCase parametros) {
        this.roles = roles;
        this.certificaciones = certificaciones;
        this.parametros = parametros;
    }

    @GetMapping("/roles")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lista el catálogo de roles")
    public ResponseEntity<List<Rol>> listarRoles() {
        return ResponseEntity.ok(roles.listarRoles());
    }

    @GetMapping("/usuarios")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lista usuarios con su rol y certificación vigente")
    public ResponseEntity<List<UsuarioAdministradoResumen>> listarUsuarios() {
        return ResponseEntity.ok(roles.listarUsuarios());
    }

    @PutMapping("/usuarios/{usuarioId}/rol")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Asigna un rol del catálogo a un usuario")
    public ResponseEntity<UsuarioConRol> cambiarRol(
            @PathVariable UUID usuarioId,
            @RequestBody RolUsuarioRequest cuerpo,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(roles.cambiarRol(usuarioId,
                new SolicitudRolUsuario(cuerpo.rol()), actor(jwt)));
    }

    @GetMapping("/comisionistas")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lista las certificaciones de comisionistas")
    public ResponseEntity<List<CertificacionComisionista>> listarComisionistas() {
        return ResponseEntity.ok(certificaciones.listarComisionistas());
    }

    @PutMapping("/comisionistas/{usuarioId}/certificacion")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Aprueba o actualiza la certificación de un comisionista")
    public ResponseEntity<CertificacionComisionista> aprobarCertificacion(
            @PathVariable UUID usuarioId,
            @RequestBody CertificacionComisionistaRequest cuerpo,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(certificaciones.aprobar(usuarioId,
                new SolicitudCertificacionComisionista(cuerpo.numeroLicencia(),
                        cuerpo.entidadCertificadora(), cuerpo.certificadoDesde(),
                        cuerpo.certificadoHasta(), cuerpo.activo()), actor(jwt)));
    }

    @GetMapping("/parametros")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Lista los parámetros de negocio")
    public ResponseEntity<List<ParametroSistema>> listarParametros() {
        return ResponseEntity.ok(parametros.listar());
    }

    @PutMapping("/parametros/{clave}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Actualiza el valor de un parámetro de negocio")
    public ResponseEntity<ParametroSistema> actualizarParametro(
            @PathVariable String clave,
            @RequestBody ParametroSistemaRequest cuerpo,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(parametros.actualizar(clave,
                new SolicitudParametroSistema(cuerpo.valor(), cuerpo.descripcion()), actor(jwt)));
    }

    /** El actor de auditoría es el {@code sub} del JWT; con {@code .roles()} de test no hay JWT. */
    private UUID actor(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            return null;
        }
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
