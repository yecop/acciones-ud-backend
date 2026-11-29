package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.comisionistas.application.port.out.ComisionistasRepositoryPort;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaDuplicadaException;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Asociacion;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Cliente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Comisionistas, asociaciones y estrategias sobre las tablas de V14 (SCRUM-52). */
public class ComisionistasJdbcAdapter implements ComisionistasRepositoryPort {

    private static final String COMISIONISTA = """
            SELECT c.usuario_id, trim(concat_ws(' ', u.nombre, u.apellido)) AS nombre, c.numero_licencia,
                   c.entidad_certificadora, c.certificado_desde, c.certificado_hasta,
                   (c.activo AND eu.nombre = 'ACTIVO') AS activo
            FROM comisionista c
            JOIN usuario u ON u.id = c.usuario_id
            JOIN estado_usuario eu ON eu.id = u.estado_usuario_id
            """;

    private static final String CLIENTE = """
            SELECT u.id, trim(concat_ws(' ', u.nombre, u.apellido)) AS nombre, u.correo,
                   ne.nombre AS nivel_experiencia, i.nivel_riesgo, a.asignada_en
            FROM asignacion_comisionista a
            JOIN inversionista i ON i.usuario_id = a.inversionista_id
            JOIN usuario u ON u.id = i.usuario_id
            JOIN nivel_experiencia ne ON ne.id = i.nivel_experiencia_id
            WHERE a.comisionista_id = ? AND a.finalizada_en IS NULL
            """;

    private static final String ESTRATEGIA = """
            SELECT e.id, e.asignacion_id, a.inversionista_id, e.nombre, e.descripcion, e.activa, e.creada_en
            FROM estrategia_cliente e
            JOIN asignacion_comisionista a ON a.id = e.asignacion_id
            WHERE a.comisionista_id = ? AND a.finalizada_en IS NULL
            """;

    private static final RowMapper<Comisionista> MAPA_COMISIONISTA = (rs, i) -> new Comisionista(
            rs.getObject("usuario_id", UUID.class), rs.getString("nombre"), rs.getString("numero_licencia"),
            rs.getString("entidad_certificadora"), fecha(rs, "certificado_desde"),
            fecha(rs, "certificado_hasta"), rs.getBoolean("activo"));

    private static final RowMapper<Asociacion> MAPA_ASOCIACION = (rs, i) -> new Asociacion(
            rs.getObject("id", UUID.class), rs.getObject("inversionista_id", UUID.class),
            rs.getObject("comisionista_id", UUID.class), instante(rs, "asignada_en"),
            instante(rs, "finalizada_en"));

    private static final RowMapper<Cliente> MAPA_CLIENTE = (rs, i) -> new Cliente(
            rs.getObject("id", UUID.class), rs.getString("nombre"), rs.getString("correo"),
            rs.getString("nivel_experiencia"), rs.getString("nivel_riesgo"), instante(rs, "asignada_en"));

    private static final RowMapper<Estrategia> MAPA_ESTRATEGIA = (rs, i) -> new Estrategia(
            rs.getObject("id", UUID.class), rs.getObject("asignacion_id", UUID.class),
            rs.getObject("inversionista_id", UUID.class), rs.getString("nombre"), rs.getString("descripcion"),
            EstadoEstrategia.desdeActiva(rs.getBoolean("activa")), instante(rs, "creada_en"));

    private final JdbcTemplate jdbc;

    public ComisionistasJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public List<Comisionista> listarComisionistas() {
        return jdbc.query(COMISIONISTA + " ORDER BY nombre, c.usuario_id", MAPA_COMISIONISTA);
    }

    @Override
    public Optional<Comisionista> buscarComisionista(UUID comisionistaId) {
        return jdbc.query(COMISIONISTA + " WHERE c.usuario_id = ?", MAPA_COMISIONISTA, comisionistaId)
                .stream().findFirst();
    }

    @Override
    public boolean bloquearInversionista(UUID inversionistaId) {
        return !jdbc.queryForList("SELECT usuario_id FROM inversionista WHERE usuario_id = ? FOR UPDATE",
                UUID.class, inversionistaId).isEmpty();
    }

    @Override
    public Optional<Asociacion> asociacionVigente(UUID inversionistaId) {
        return jdbc.query("""
                SELECT id, inversionista_id, comisionista_id, asignada_en, finalizada_en
                FROM asignacion_comisionista
                WHERE inversionista_id = ? AND finalizada_en IS NULL
                """, MAPA_ASOCIACION, inversionistaId).stream().findFirst();
    }

    @Override
    public void guardarAsociacion(Asociacion asociacion) {
        jdbc.update("""
                INSERT INTO asignacion_comisionista (id, inversionista_id, comisionista_id, asignada_en)
                VALUES (?, ?, ?, ?)
                """, asociacion.id(), asociacion.inversionistaId(), asociacion.comisionistaId(),
                Timestamp.from(asociacion.asignadaEn()));
    }

    @Override
    public void finalizarAsociacion(UUID asociacionId, Instant finalizadaEn) {
        jdbc.update("UPDATE asignacion_comisionista SET finalizada_en = ? WHERE id = ? AND finalizada_en IS NULL",
                Timestamp.from(finalizadaEn), asociacionId);
    }

    @Override
    public Pagina<Cliente> clientesDe(UUID comisionistaId, int pagina, int tamano) {
        long total = contar("SELECT count(*) FROM asignacion_comisionista "
                + "WHERE comisionista_id = ? AND finalizada_en IS NULL", comisionistaId);
        List<Cliente> clientes = jdbc.query(CLIENTE + " ORDER BY nombre, u.id LIMIT ? OFFSET ?", MAPA_CLIENTE,
                comisionistaId, tamano, (long) pagina * tamano);
        return Pagina.de(clientes, pagina, tamano, total);
    }

    @Override
    public Optional<Cliente> clienteDe(UUID comisionistaId, UUID clienteId) {
        return jdbc.query(CLIENTE + " AND a.inversionista_id = ?", MAPA_CLIENTE, comisionistaId, clienteId)
                .stream().findFirst();
    }

    @Override
    public Pagina<Estrategia> estrategiasDe(UUID comisionistaId, UUID clienteId, EstadoEstrategia estado,
                                            int pagina, int tamano) {
        StringBuilder filtros = new StringBuilder();
        List<Object> argumentos = new ArrayList<>();
        argumentos.add(comisionistaId);
        if (clienteId != null) {
            filtros.append(" AND a.inversionista_id = ?");
            argumentos.add(clienteId);
        }
        if (estado != null) {
            filtros.append(" AND e.activa = ?");
            argumentos.add(estado.activa());
        }
        long total = contar("SELECT count(*) FROM (" + ESTRATEGIA + filtros + ") t", argumentos.toArray());
        argumentos.add(tamano);
        argumentos.add((long) pagina * tamano);
        List<Estrategia> estrategias = jdbc.query(ESTRATEGIA + filtros + " ORDER BY e.creada_en DESC, e.id"
                + " LIMIT ? OFFSET ?", MAPA_ESTRATEGIA, argumentos.toArray());
        return Pagina.de(estrategias, pagina, tamano, total);
    }

    @Override
    public Optional<Estrategia> estrategiaDe(UUID comisionistaId, UUID estrategiaId) {
        return jdbc.query(ESTRATEGIA + " AND e.id = ?", MAPA_ESTRATEGIA, comisionistaId, estrategiaId)
                .stream().findFirst();
    }

    @Override
    public void guardarEstrategia(Estrategia estrategia) {
        try {
            jdbc.update("""
                    INSERT INTO estrategia_cliente (id, asignacion_id, nombre, descripcion, activa, creada_en)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, estrategia.id(), estrategia.asignacionId(), estrategia.nombre(), estrategia.descripcion(),
                    estrategia.estado().activa(), Timestamp.from(estrategia.creadaEn()));
        } catch (DuplicateKeyException e) {
            throw new EstrategiaDuplicadaException();
        }
    }

    @Override
    public void actualizarEstrategia(Estrategia estrategia) {
        try {
            jdbc.update("UPDATE estrategia_cliente SET nombre = ?, descripcion = ?, activa = ? WHERE id = ?",
                    estrategia.nombre(), estrategia.descripcion(), estrategia.estado().activa(), estrategia.id());
        } catch (DuplicateKeyException e) {
            throw new EstrategiaDuplicadaException();
        }
    }

    private long contar(String sql, Object... argumentos) {
        Long total = jdbc.queryForObject(sql, Long.class, argumentos);
        return total == null ? 0 : total;
    }

    private static LocalDate fecha(ResultSet rs, String columna) throws SQLException {
        Date valor = rs.getDate(columna);
        return valor == null ? null : valor.toLocalDate();
    }

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        Timestamp valor = rs.getTimestamp(columna);
        return valor == null ? null : valor.toInstant();
    }
}
