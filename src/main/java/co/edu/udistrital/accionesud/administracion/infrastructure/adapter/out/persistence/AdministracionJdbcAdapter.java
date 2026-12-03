package co.edu.udistrital.accionesud.administracion.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.administracion.domain.exception.LicenciaComisionistaDuplicadaException;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;
import co.edu.udistrital.accionesud.administracion.domain.model.Rol;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministrado;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministradoResumen;
import co.edu.udistrital.accionesud.administracion.domain.port.out.AdministracionRepositoryPort;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Administración de roles, certificaciones y parámetros sobre PostgreSQL (SCRUM-48).
 *
 * <p>Cada lectura va a la base de datos, sin caché propia: un cambio confirmado por un
 * administrador se observa en la siguiente consulta.</p>
 */
@Component
@Profile("!test")
public class AdministracionJdbcAdapter implements AdministracionRepositoryPort {

    private static final String ROL = "SELECT id, nombre FROM rol";
    private static final String USUARIO = """
            SELECT u.id, r.nombre AS rol, eu.nombre AS estado
            FROM usuario u
            JOIN rol r ON r.id = u.rol_id
            JOIN estado_usuario eu ON eu.id = u.estado_usuario_id
            WHERE u.id = ?
            """;
    private static final String COMISIONISTA = """
            SELECT c.usuario_id, c.numero_licencia, c.entidad_certificadora,
                   c.certificado_desde, c.certificado_hasta, c.activo
            FROM comisionista c
            """;
    private static final String PARAMETRO = "SELECT clave, valor, descripcion FROM parametro_sistema";

    private static final RowMapper<Rol> MAPA_ROL = (rs, i) -> new Rol(rs.getShort("id"), rs.getString("nombre"));

    private static final RowMapper<UsuarioAdministrado> MAPA_USUARIO = (rs, i) -> new UsuarioAdministrado(
            rs.getObject("id", UUID.class), rs.getString("rol"), rs.getString("estado"));

    private static final RowMapper<CertificacionComisionista> MAPA_COMISIONISTA = (rs, i) ->
            new CertificacionComisionista(
                    rs.getObject("usuario_id", UUID.class),
                    rs.getString("numero_licencia"),
                    rs.getString("entidad_certificadora"),
                    fecha(rs, "certificado_desde"),
                    fecha(rs, "certificado_hasta"),
                    rs.getBoolean("activo"));

    private static final RowMapper<ParametroSistema> MAPA_PARAMETRO = (rs, i) -> new ParametroSistema(
            rs.getString("clave"), rs.getString("valor"), rs.getString("descripcion"));

    private final JdbcTemplate jdbc;

    public AdministracionJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public List<Rol> listarRoles() {
        return jdbc.query(ROL + " ORDER BY id", MAPA_ROL);
    }

    @Override
    public List<UsuarioAdministradoResumen> listarUsuarios() {
        return jdbc.query("""
                SELECT u.id,
                       concat_ws(' ', NULLIF(trim(u.nombre), ''), NULLIF(trim(u.apellido), '')) AS nombre,
                       r.nombre AS rol,
                       u.correo,
                       CASE WHEN r.nombre = 'COMISIONISTA'
                                 AND c.activo = TRUE
                                 AND c.certificado_desde <= CURRENT_DATE
                                 AND (c.certificado_hasta IS NULL OR c.certificado_hasta >= CURRENT_DATE)
                            THEN TRUE ELSE FALSE END AS certificado
                FROM usuario u
                JOIN rol r ON r.id = u.rol_id
                LEFT JOIN comisionista c ON c.usuario_id = u.id
                ORDER BY lower(u.nombre), lower(u.apellido), u.id
                """, (rs, fila) -> new UsuarioAdministradoResumen(
                rs.getObject("id", UUID.class), rs.getString("nombre"), rs.getString("rol"),
                rs.getBoolean("certificado"), rs.getString("correo")));
    }

    @Override
    public Optional<Rol> buscarRol(String nombre) {
        return jdbc.query(ROL + " WHERE upper(nombre) = upper(?)", MAPA_ROL, nombre).stream().findFirst();
    }

    @Override
    public Optional<UsuarioAdministrado> buscarUsuario(UUID usuarioId) {
        return jdbc.query(USUARIO, MAPA_USUARIO, usuarioId).stream().findFirst();
    }

    @Override
    public void actualizarRol(UUID usuarioId, short rolId) {
        jdbc.update("UPDATE usuario SET rol_id = ? WHERE id = ?", rolId, usuarioId);
    }

    @Override
    public long bloquearYContarOtrosAdministradoresActivos(UUID usuarioId) {
        List<UUID> administradores = jdbc.query("""
                SELECT u.id
                FROM usuario u
                JOIN rol r ON r.id = u.rol_id
                JOIN estado_usuario eu ON eu.id = u.estado_usuario_id
                WHERE r.nombre = 'ADMIN' AND eu.nombre = 'ACTIVO'
                ORDER BY u.id
                FOR UPDATE OF u
                """, (rs, row) -> rs.getObject("id", UUID.class));
        return administradores.stream().filter(id -> !id.equals(usuarioId)).count();
    }

    @Override
    public List<CertificacionComisionista> listarComisionistas() {
        return jdbc.query(COMISIONISTA + " ORDER BY c.numero_licencia, c.usuario_id", MAPA_COMISIONISTA);
    }

    @Override
    public Optional<CertificacionComisionista> buscarComisionista(UUID usuarioId) {
        return jdbc.query(COMISIONISTA + " WHERE c.usuario_id = ?", MAPA_COMISIONISTA, usuarioId)
                .stream().findFirst();
    }

    @Override
    public boolean existeLicencia(String numeroLicencia, UUID exceptoUsuarioId) {
        Long total = jdbc.queryForObject("""
                SELECT count(*) FROM comisionista
                WHERE upper(numero_licencia) = upper(?) AND usuario_id <> ?
                """, Long.class, numeroLicencia, exceptoUsuarioId);
        return total != null && total > 0;
    }

    @Override
    public void guardarCertificacion(CertificacionComisionista certificacion) {
        try {
            jdbc.update("""
                    INSERT INTO comisionista (usuario_id, numero_licencia, entidad_certificadora,
                                              certificado_desde, certificado_hasta, activo)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (usuario_id) DO UPDATE SET
                        numero_licencia = EXCLUDED.numero_licencia,
                        entidad_certificadora = EXCLUDED.entidad_certificadora,
                        certificado_desde = EXCLUDED.certificado_desde,
                        certificado_hasta = EXCLUDED.certificado_hasta,
                        activo = EXCLUDED.activo
                    """, (PreparedStatement ps) -> {
                ps.setObject(1, certificacion.usuarioId());
                ps.setString(2, certificacion.numeroLicencia());
                ps.setString(3, certificacion.entidadCertificadora());
                ps.setDate(4, aSqlDate(certificacion.certificadoDesde()));
                ps.setDate(5, aSqlDate(certificacion.certificadoHasta()));
                ps.setBoolean(6, certificacion.activo());
            });
        } catch (DuplicateKeyException ex) {
            throw new LicenciaComisionistaDuplicadaException(certificacion.numeroLicencia());
        }
    }

    @Override
    public List<ParametroSistema> listarParametros() {
        return jdbc.query(PARAMETRO + " ORDER BY clave", MAPA_PARAMETRO);
    }

    @Override
    public Optional<ParametroSistema> buscarParametro(String clave) {
        return jdbc.query(PARAMETRO + " WHERE clave = ?", MAPA_PARAMETRO, clave).stream().findFirst();
    }

    @Override
    public void actualizarParametro(String clave, String valor, String descripcion) {
        jdbc.update("UPDATE parametro_sistema SET valor = ?, descripcion = ? WHERE clave = ?",
                valor, descripcion, clave);
    }

    private static LocalDate fecha(ResultSet rs, String columna) throws SQLException {
        Date fecha = rs.getDate(columna);
        return fecha == null ? null : fecha.toLocalDate();
    }

    private static Date aSqlDate(LocalDate fecha) {
        return fecha == null ? null : Date.valueOf(fecha);
    }
}
