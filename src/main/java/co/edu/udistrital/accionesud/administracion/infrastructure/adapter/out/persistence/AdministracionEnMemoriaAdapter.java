package co.edu.udistrital.accionesud.administracion.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.administracion.domain.exception.LicenciaComisionistaDuplicadaException;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;
import co.edu.udistrital.accionesud.administracion.domain.model.Rol;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministrado;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministradoResumen;
import co.edu.udistrital.accionesud.administracion.domain.port.out.AdministracionRepositoryPort;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Administración en memoria para el perfil {@code test} (sin base de datos).
 *
 * <p>Parte de las mismas semillas que las migraciones (roles y parámetros) y permite registrar
 * usuarios desde las pruebas con {@link #registrarUsuario(UUID, String, String)}. En perfiles con
 * base de datos se usa {@link AdministracionJdbcAdapter}.</p>
 */
@Component
@Profile("test")
public class AdministracionEnMemoriaAdapter implements AdministracionRepositoryPort {

    private final Map<Short, Rol> roles = new LinkedHashMap<>();
    private final Map<UUID, UsuarioAdministrado> usuarios = new ConcurrentHashMap<>();
    private final Map<UUID, String> nombres = new ConcurrentHashMap<>();
    private final Map<UUID, CertificacionComisionista> comisionistas = new ConcurrentHashMap<>();
    private final Map<String, ParametroSistema> parametros = new LinkedHashMap<>();

    public AdministracionEnMemoriaAdapter() {
        registrarRol((short) 1, "INVERSIONISTA");
        registrarRol((short) 2, "COMISIONISTA");
        registrarRol((short) 3, "ADMIN");
        registrarRol((short) 4, "LEGAL");
        registrarRol((short) 5, "JUNTA_DIRECTIVA");

        registrarParametro("comision.porcentaje", "2.00",
                "Porcentaje de comisión sobre el total de la transacción");
        registrarParametro("comision.reparto.plataforma", "60.00",
                "Porcentaje de la comisión para Acciones UD con comisionista");
        registrarParametro("comision.reparto.comisionista", "40.00",
                "Porcentaje de la comisión para el comisionista");
    }

    private void registrarRol(short id, String nombre) {
        roles.put(id, new Rol(id, nombre));
    }

    private void registrarParametro(String clave, String valor, String descripcion) {
        parametros.put(clave, new ParametroSistema(clave, valor, descripcion));
    }

    /** Alta de usuario usada por las pruebas de integración del perfil {@code test}. */
    public void registrarUsuario(UUID id, String rol, String estado) {
        registrarUsuario(id, "Usuario " + id, rol, estado);
    }

    /** Alta de usuario con nombre para pruebas del listado administrativo. */
    public void registrarUsuario(UUID id, String nombre, String rol, String estado) {
        usuarios.put(id, new UsuarioAdministrado(id, rol, estado));
        nombres.put(id, nombre == null ? "" : nombre);
    }

    /** Restablece roles, usuarios, certificaciones y parámetros a las semillas (aislamiento de tests). */
    public void limpiar() {
        usuarios.clear();
        nombres.clear();
        comisionistas.clear();
        parametros.clear();
        registrarParametro("comision.porcentaje", "2.00",
                "Porcentaje de comisión sobre el total de la transacción");
        registrarParametro("comision.reparto.plataforma", "60.00",
                "Porcentaje de la comisión para Acciones UD con comisionista");
        registrarParametro("comision.reparto.comisionista", "40.00",
                "Porcentaje de la comisión para el comisionista");
    }

    @Override
    public List<Rol> listarRoles() {
        return roles.values().stream().sorted(Comparator.comparing(Rol::id)).toList();
    }

    @Override
    public List<UsuarioAdministradoResumen> listarUsuarios() {
        LocalDate hoy = LocalDate.now();
        return usuarios.values().stream()
                .map(usuario -> {
                    CertificacionComisionista certificacion = comisionistas.get(usuario.id());
                    boolean certificado = usuario.tieneRol("COMISIONISTA")
                            && certificacion != null && certificacion.habilitadoEn(hoy);
                    return new UsuarioAdministradoResumen(usuario.id(), nombres.get(usuario.id()),
                            usuario.rol(), certificado);
                })
                .sorted(Comparator.comparing(UsuarioAdministradoResumen::nombre, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(UsuarioAdministradoResumen::id))
                .toList();
    }

    @Override
    public Optional<Rol> buscarRol(String nombre) {
        return roles.values().stream()
                .filter(rol -> rol.nombre().equalsIgnoreCase(nombre == null ? "" : nombre.strip()))
                .findFirst();
    }

    @Override
    public Optional<UsuarioAdministrado> buscarUsuario(UUID usuarioId) {
        return Optional.ofNullable(usuarios.get(usuarioId));
    }

    @Override
    public void actualizarRol(UUID usuarioId, short rolId) {
        Rol rol = roles.get(rolId);
        UsuarioAdministrado actual = usuarios.get(usuarioId);
        if (rol == null || actual == null) {
            return;
        }
        usuarios.put(usuarioId, new UsuarioAdministrado(usuarioId, rol.nombre(), actual.estado()));
    }

    @Override
    public long bloquearYContarOtrosAdministradoresActivos(UUID usuarioId) {
        return usuarios.values().stream()
                .filter(usuario -> !usuario.id().equals(usuarioId))
                .filter(UsuarioAdministrado::activo)
                .filter(usuario -> usuario.tieneRol("ADMIN"))
                .count();
    }

    @Override
    public List<CertificacionComisionista> listarComisionistas() {
        return comisionistas.values().stream()
                .sorted(Comparator.comparing(CertificacionComisionista::numeroLicencia)
                        .thenComparing(CertificacionComisionista::usuarioId))
                .toList();
    }

    @Override
    public Optional<CertificacionComisionista> buscarComisionista(UUID usuarioId) {
        return Optional.ofNullable(comisionistas.get(usuarioId));
    }

    @Override
    public boolean existeLicencia(String numeroLicencia, UUID exceptoUsuarioId) {
        String buscada = numeroLicencia == null ? "" : numeroLicencia.strip();
        return comisionistas.values().stream()
                .filter(certificacion -> !Objects.equals(certificacion.usuarioId(), exceptoUsuarioId))
                .anyMatch(certificacion -> certificacion.numeroLicencia().equalsIgnoreCase(buscada));
    }

    @Override
    public void guardarCertificacion(CertificacionComisionista certificacion) {
        if (existeLicencia(certificacion.numeroLicencia(), certificacion.usuarioId())) {
            throw new LicenciaComisionistaDuplicadaException(certificacion.numeroLicencia());
        }
        comisionistas.put(certificacion.usuarioId(), certificacion);
    }

    @Override
    public List<ParametroSistema> listarParametros() {
        return parametros.values().stream().sorted(Comparator.comparing(ParametroSistema::clave)).toList();
    }

    @Override
    public Optional<ParametroSistema> buscarParametro(String clave) {
        return Optional.ofNullable(parametros.get(clave));
    }

    @Override
    public void actualizarParametro(String clave, String valor, String descripcion) {
        parametros.put(clave, new ParametroSistema(clave, valor, descripcion));
    }
}
