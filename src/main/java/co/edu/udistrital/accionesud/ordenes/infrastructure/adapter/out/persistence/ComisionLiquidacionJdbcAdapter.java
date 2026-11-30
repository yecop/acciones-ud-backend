package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionLiquidada;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Persistencia JDBC de comisiones liquidadas (SCRUM-45). */
public class ComisionLiquidacionJdbcAdapter implements ComisionLiquidacionRepositoryPort {

    private final JdbcTemplate jdbc;

    public ComisionLiquidacionJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<DatosOrdenComision> buscarDatosOrden(UUID ordenId) {
        return jdbc.query("""
                        SELECT cc.inversionista_id, o.comisionista_id
                        FROM orden o
                        JOIN cuenta_corretaje cc ON cc.id = o.cuenta_id
                        WHERE o.id = ?
                        """,
                (ResultSet rs) -> rs.next() ? Optional.of(new DatosOrdenComision(
                        (UUID) rs.getObject("inversionista_id"),
                        (UUID) rs.getObject("comisionista_id"))) : Optional.empty(), ordenId);
    }

    @Override
    public Optional<ComisionLiquidada> buscarPorTransaccion(UUID transaccionId) {
        return jdbc.query("""
                        SELECT transaccion_id, orden_id, porcentaje, monto_total, monto_plataforma,
                               monto_comisionista, comisionista_id, liquidada_en, trace_id
                        FROM comision
                        WHERE transaccion_id = ?
                        """,
                (ResultSet rs) -> rs.next() ? Optional.of(leer(rs)) : Optional.empty(), transaccionId);
    }

    @Override
    public boolean existeTransaccionReal(UUID transaccionId, UUID ordenId) {
        Boolean existe = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM transaccion
                               WHERE id = ? AND orden_id = ? AND simulada = FALSE)
                """, Boolean.class, transaccionId, ordenId);
        return Boolean.TRUE.equals(existe);
    }

    @Override
    public boolean guardar(ComisionLiquidada comision) {
        int insertados = jdbc.update("""
                INSERT INTO comision (transaccion_id, orden_id, porcentaje, monto_total,
                                      monto_plataforma, monto_comisionista, comisionista_id,
                                      liquidada_en, trace_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (transaccion_id) DO NOTHING
                """,
                comision.transaccionId(), comision.ordenId(), comision.porcentaje(),
                comision.montoTotal(), comision.montoPlataforma(), comision.montoComisionista(),
                comision.comisionistaId(), java.sql.Timestamp.from(comision.liquidadaEn()),
                comision.traceId());
        return insertados == 1;
    }

    @Override
    public int contarPorTransaccion(UUID transaccionId) {
        Integer total = jdbc.queryForObject(
                "SELECT count(*) FROM comision WHERE transaccion_id = ?", Integer.class, transaccionId);
        return total == null ? 0 : total;
    }

    private static ComisionLiquidada leer(ResultSet rs) throws SQLException {
        java.sql.Timestamp liquidada = rs.getTimestamp("liquidada_en");
        return new ComisionLiquidada(
                (UUID) rs.getObject("transaccion_id"),
                (UUID) rs.getObject("orden_id"),
                rs.getBigDecimal("porcentaje"),
                rs.getBigDecimal("monto_total"),
                rs.getBigDecimal("monto_plataforma"),
                rs.getBigDecimal("monto_comisionista"),
                (UUID) rs.getObject("comisionista_id"),
                liquidada == null ? null : liquidada.toInstant(),
                rs.getString("trace_id"));
    }
}
