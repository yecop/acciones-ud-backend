package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.EjecucionInternacionalRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.TransaccionSimulada;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Persistencia JDBC de fills y transacciones simuladas internacionales (SCRUM-44). */
public class EjecucionInternacionalJdbcAdapter implements EjecucionInternacionalRepositoryPort {

    private final JdbcTemplate jdbc;

    public EjecucionInternacionalJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public boolean guardarEjecucion(EjecucionSimulada ejecucion) {
        int insertados = jdbc.update("""
                INSERT INTO orden_ejecucion (orden_id, id_ejecucion_externa, cantidad_ejecutada,
                                             precio_ejecucion, ejecutada_en, trace_id)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (id_ejecucion_externa) DO NOTHING
                """,
                ejecucion.ordenId(), ejecucion.idEjecucionExterna(), ejecucion.cantidad(),
                ejecucion.precio(), timestamp(ejecucion.ejecutadaEn()), ejecucion.traceId());
        return insertados == 1;
    }

    @Override
    public void guardarTransaccion(TransaccionSimulada transaccion) {
        jdbc.update("""
                INSERT INTO transaccion (id, orden_id, cantidad_ejecutada, precio_ejecucion,
                                         ejecutada_en, referencia_externa, simulada, trace_id)
                VALUES (?, ?, ?, ?, ?, ?, TRUE, ?)
                ON CONFLICT (orden_id) DO UPDATE SET
                    cantidad_ejecutada = EXCLUDED.cantidad_ejecutada,
                    precio_ejecucion = EXCLUDED.precio_ejecucion,
                    ejecutada_en = EXCLUDED.ejecutada_en,
                    referencia_externa = EXCLUDED.referencia_externa,
                    simulada = TRUE
                """,
                transaccion.id(), transaccion.ordenId(), transaccion.cantidad(), transaccion.precio(),
                timestamp(transaccion.ejecutadaEn()), transaccion.referenciaExterna(), transaccion.traceId());
    }

    @Override
    public Optional<TransaccionSimulada> buscarTransaccion(UUID ordenId) {
        return jdbc.query("""
                        SELECT id, orden_id, cantidad_ejecutada, precio_ejecucion, ejecutada_en,
                               referencia_externa, trace_id
                        FROM transaccion
                        WHERE orden_id = ? AND simulada = TRUE
                        """,
                (ResultSet rs) -> rs.next() ? Optional.of(leerTransaccion(rs)) : Optional.empty(),
                ordenId);
    }

    @Override
    public boolean existeTransaccion(UUID ordenId) {
        Boolean existe = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM transaccion WHERE orden_id = ?)", Boolean.class, ordenId);
        return Boolean.TRUE.equals(existe);
    }

    @Override
    public int numeroEjecuciones(UUID ordenId) {
        Integer total = jdbc.queryForObject(
                "SELECT count(*) FROM orden_ejecucion WHERE orden_id = ?", Integer.class, ordenId);
        return total == null ? 0 : total;
    }

    private static java.sql.Timestamp timestamp(Instant instante) {
        return java.sql.Timestamp.from(instante);
    }

    private static TransaccionSimulada leerTransaccion(ResultSet rs) throws SQLException {
        return new TransaccionSimulada(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("orden_id"),
                rs.getInt("cantidad_ejecutada"),
                rs.getBigDecimal("precio_ejecucion"),
                rs.getTimestamp("ejecutada_en").toInstant(),
                rs.getString("referencia_externa"),
                rs.getString("trace_id"),
                true);
    }
}
