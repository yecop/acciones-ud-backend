package co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Implementación real de {@link AccesoComisionistaPort} sobre {@code asignacion_comisionista}
 * (SCRUM-52; se activa con {@code accionesud.integraciones.comisionistas=jdbc}).
 *
 * <p>Para ver u operar la información del cliente, la relación debe estar vigente y el
 * comisionista seguir activo y con la certificación vigente. {@link #comisionistaVigenteDe}
 * solo mira la relación, porque se usa para repartir la comisión.</p>
 */
public class AccesoComisionistaJdbcAdapter implements AccesoComisionistaPort {

    private final JdbcTemplate jdbc;

    public AccesoComisionistaJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public boolean puedeAcceder(UUID comisionistaId, UUID inversionistaId) {
        if (comisionistaId == null || inversionistaId == null) {
            return false;
        }
        Boolean puede = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM asignacion_comisionista a
                    JOIN comisionista c ON c.usuario_id = a.comisionista_id
                    JOIN usuario u ON u.id = c.usuario_id
                    JOIN estado_usuario eu ON eu.id = u.estado_usuario_id
                    WHERE a.comisionista_id = ? AND a.inversionista_id = ? AND a.finalizada_en IS NULL
                      AND c.activo AND eu.nombre = 'ACTIVO'
                      AND c.certificado_desde <= current_date
                      AND (c.certificado_hasta IS NULL OR c.certificado_hasta >= current_date))
                """, Boolean.class, comisionistaId, inversionistaId);
        return Boolean.TRUE.equals(puede);
    }

    @Override
    public Optional<UUID> comisionistaVigenteDe(UUID inversionistaId) {
        if (inversionistaId == null) {
            return Optional.empty();
        }
        return jdbc.queryForList("""
                SELECT comisionista_id FROM asignacion_comisionista
                WHERE inversionista_id = ? AND finalizada_en IS NULL
                """, UUID.class, inversionistaId).stream().findFirst();
    }
}
