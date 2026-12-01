package co.edu.udistrital.accionesud.administracion.domain.port.out;

import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;
import co.edu.udistrital.accionesud.administracion.domain.model.Rol;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministrado;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de salida de la administración de roles, certificaciones y parámetros.
 *
 * <p>La base de datos es la fuente de verdad: cada método lee o escribe directamente las
 * tablas {@code usuario}, {@code rol}, {@code comisionista} y {@code parametro_sistema}.</p>
 */
public interface AdministracionRepositoryPort {

    List<Rol> listarRoles();

    Optional<Rol> buscarRol(String nombre);

    Optional<UsuarioAdministrado> buscarUsuario(UUID usuarioId);

    void actualizarRol(UUID usuarioId, short rolId);

    /** Administradores activos distintos del usuario indicado (para no dejar el sistema sin ADMIN). */
    long contarOtrosAdministradoresActivos(UUID usuarioId);

    List<CertificacionComisionista> listarComisionistas();

    Optional<CertificacionComisionista> buscarComisionista(UUID usuarioId);

    /** {@code true} si otro comisionista ya tiene ese número de licencia. */
    boolean existeLicencia(String numeroLicencia, UUID exceptoUsuarioId);

    /** Inserta o actualiza la certificación del comisionista. */
    void guardarCertificacion(CertificacionComisionista certificacion);

    List<ParametroSistema> listarParametros();

    Optional<ParametroSistema> buscarParametro(String clave);

    void actualizarParametro(String clave, String valor, String descripcion);
}
