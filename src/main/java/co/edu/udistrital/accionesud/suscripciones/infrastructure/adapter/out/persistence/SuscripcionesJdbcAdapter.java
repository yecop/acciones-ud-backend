package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.suscripciones.application.port.out.SuscripcionesRepositoryPort;
import co.edu.udistrital.accionesud.suscripciones.domain.model.EstadoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Plan;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Planes, suscripciones, pagos y avisos procesados sobre las tablas de V14 y V16 (SCRUM-54). */
public class SuscripcionesJdbcAdapter implements SuscripcionesRepositoryPort {

    private static final String PLAN = "SELECT id, codigo, nombre, periodo, precio, moneda FROM plan_suscripcion";

    private static final String SUSCRIPCION = """
            SELECT s.id, s.inversionista_id, s.estado, s.inicia_en, s.termina_en, s.proveedor_suscripcion_id,
                   s.sesion_pago_id, s.creada_en,
                   p.id AS plan_id, p.codigo, p.nombre, p.periodo, p.precio, p.moneda
            FROM suscripcion s
            JOIN plan_suscripcion p ON p.id = s.plan_id
            """;

    private static final RowMapper<Plan> MAPA_PLAN = (rs, i) -> plan(rs, "id");

    private static final RowMapper<Suscripcion> MAPA_SUSCRIPCION = (rs, i) -> new Suscripcion(
            rs.getObject("id", UUID.class), rs.getObject("inversionista_id", UUID.class), plan(rs, "plan_id"),
            EstadoSuscripcion.valueOf(rs.getString("estado")), instante(rs, "inicia_en"), instante(rs, "termina_en"),
            rs.getString("proveedor_suscripcion_id"), rs.getString("sesion_pago_id"), instante(rs, "creada_en"));

    private final JdbcTemplate jdbc;

    public SuscripcionesJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public List<Plan> planesActivos() {
        return jdbc.query(PLAN + " WHERE activo ORDER BY precio, id", MAPA_PLAN);
    }

    @Override
    public Optional<Plan> planActivo(String codigo) {
        return jdbc.query(PLAN + " WHERE activo AND codigo = ?", MAPA_PLAN, codigo).stream().findFirst();
    }

    @Override
    public boolean bloquearInversionista(UUID inversionistaId) {
        return !jdbc.queryForList("SELECT usuario_id FROM inversionista WHERE usuario_id = ? FOR UPDATE",
                UUID.class, inversionistaId).isEmpty();
    }

    @Override
    public Optional<Suscripcion> vigenteDe(UUID inversionistaId) {
        return jdbc.query(SUSCRIPCION + " WHERE s.inversionista_id = ? AND s.estado IN ('PENDIENTE', 'ACTIVA')",
                MAPA_SUSCRIPCION, inversionistaId).stream().findFirst();
    }

    @Override
    public Optional<Suscripcion> ultimaDe(UUID inversionistaId) {
        return jdbc.query(SUSCRIPCION + " WHERE s.inversionista_id = ? ORDER BY s.creada_en DESC, s.id LIMIT 1",
                MAPA_SUSCRIPCION, inversionistaId).stream().findFirst();
    }

    @Override
    public Optional<Suscripcion> bloquear(UUID suscripcionId) {
        return jdbc.query(SUSCRIPCION + " WHERE s.id = ? FOR UPDATE OF s", MAPA_SUSCRIPCION, suscripcionId)
                .stream().findFirst();
    }

    @Override
    public Optional<Suscripcion> bloquearPorProveedor(String proveedorSuscripcionId) {
        return jdbc.query(SUSCRIPCION + " WHERE s.proveedor_suscripcion_id = ? FOR UPDATE OF s", MAPA_SUSCRIPCION,
                proveedorSuscripcionId).stream().findFirst();
    }

    @Override
    public void guardar(Suscripcion s) {
        jdbc.update("""
                INSERT INTO suscripcion (id, inversionista_id, plan_id, estado, inicia_en, termina_en,
                                         proveedor_suscripcion_id, sesion_pago_id, creada_en)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, s.id(), s.inversionistaId(), s.plan().id(), s.estado().name(), Timestamp.from(s.iniciaEn()),
                marca(s.terminaEn()), s.proveedorSuscripcionId(), s.sesionPagoId(), Timestamp.from(s.creadaEn()));
    }

    @Override
    public void actualizar(Suscripcion s) {
        jdbc.update("""
                UPDATE suscripcion SET estado = ?, inicia_en = ?, termina_en = ?, proveedor_suscripcion_id = ?,
                                       sesion_pago_id = ?
                WHERE id = ?
                """, s.estado().name(), Timestamp.from(s.iniciaEn()), marca(s.terminaEn()),
                s.proveedorSuscripcionId(), s.sesionPagoId(), s.id());
    }

    @Override
    public boolean registrarAviso(String proveedor, String eventoId) {
        return jdbc.update("""
                INSERT INTO evento_pago_procesado (proveedor, evento_id) VALUES (?, ?)
                ON CONFLICT (proveedor, evento_id) DO NOTHING
                """, proveedor, eventoId) == 1;
    }

    @Override
    public boolean registrarPago(UUID suscripcionId, BigDecimal monto, String moneda, EstadoPago estado,
                                 String referencia, Instant pagadoEn) {
        return jdbc.update("""
                INSERT INTO pago_suscripcion (id, suscripcion_id, monto, moneda, estado, referencia_proveedor,
                                              pagado_en)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (referencia_proveedor) DO NOTHING
                """, UUID.randomUUID(), suscripcionId, monto, moneda, estado.name(), referencia,
                marca(pagadoEn)) == 1;
    }

    private static Plan plan(ResultSet rs, String columnaId) throws SQLException {
        return new Plan(rs.getShort(columnaId), rs.getString("codigo"), rs.getString("nombre"),
                Plan.Periodo.valueOf(rs.getString("periodo")), rs.getBigDecimal("precio"),
                rs.getString("moneda").trim());
    }

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        Timestamp valor = rs.getTimestamp(columna);
        return valor == null ? null : valor.toInstant();
    }

    private static Timestamp marca(Instant instante) {
        return instante == null ? null : Timestamp.from(instante);
    }
}
