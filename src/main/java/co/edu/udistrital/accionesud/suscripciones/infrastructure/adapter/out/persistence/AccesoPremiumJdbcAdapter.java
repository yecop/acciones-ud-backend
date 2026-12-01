package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.shared.application.port.out.AccesoPremiumPort;
import co.edu.udistrital.accionesud.shared.domain.premium.PlanSuscripcion;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Objects;
import java.util.UUID;

/**
 * Implementación real de {@link AccesoPremiumPort} (SCRUM-54; {@code accionesud.integraciones.premium=jdbc}).
 *
 * <p>Es PREMIUM quien tiene una suscripción en estado {@code ACTIVA}. El estado lo mantiene el
 * webhook de Stripe: una renovación que no se cobra la pasa a VENCIDA y una cancelación a CANCELADA,
 * así que no se compara {@code termina_en} con el reloj (un aviso de renovación demorado no corta
 * el acceso).</p>
 */
public class AccesoPremiumJdbcAdapter implements AccesoPremiumPort {

    private final JdbcTemplate jdbc;

    public AccesoPremiumJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public PlanSuscripcion planDe(UUID usuarioId) {
        if (usuarioId == null) {
            return PlanSuscripcion.BASICO;
        }
        Boolean activa = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM suscripcion WHERE inversionista_id = ? AND estado = 'ACTIVA')",
                Boolean.class, usuarioId);
        return Boolean.TRUE.equals(activa) ? PlanSuscripcion.PREMIUM : PlanSuscripcion.BASICO;
    }
}
