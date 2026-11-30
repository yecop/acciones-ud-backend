package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.SingleFlightPort;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * [C3-CRÍTICO] Single-flight real entre instancias: {@code pg_advisory_lock} sobre una conexión
 * dedicada, adquirido antes del POST y liberado siempre en {@code finally}. La UNIQUE de BD es
 * una barrera de persistencia, no un mecanismo de concurrencia.
 */
public class SingleFlightJdbcAdapter implements SingleFlightPort {

    private final JdbcTemplate jdbc;

    public SingleFlightJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public <T> T conLock(String clientOrderId, Supplier<T> trabajo) {
        return jdbc.execute((ConnectionCallback<T>) connection -> {
            adquirir(connection, clientOrderId);
            try {
                return trabajo.get();
            } finally {
                liberar(connection, clientOrderId);
            }
        });
    }

    private void adquirir(Connection connection, String clientOrderId) {
        ejecutar(connection, "SELECT pg_advisory_lock(hashtextextended(?, 0))", clientOrderId);
    }

    private void liberar(Connection connection, String clientOrderId) {
        ejecutar(connection, "SELECT pg_advisory_unlock(hashtextextended(?, 0))", clientOrderId);
    }

    private void ejecutar(Connection connection, String sql, String clientOrderId) {
        try (PreparedStatement sentencia = connection.prepareStatement(sql)) {
            sentencia.setString(1, clientOrderId);
            sentencia.executeQuery().close();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo coordinar el envío de la orden", e);
        }
    }
}
