package co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.out.persistencia;

import co.edu.udistrital.accionesud.auditoria.application.dto.FiltroEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.dto.PaginaEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.port.out.EventoAuditoriaRepositoryPort;
import co.edu.udistrital.accionesud.auditoria.domain.model.EventoAuditoria;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Consulta paginada de {@code auditoria_evento} en PostgreSQL (V12). Solo lee: la tabla es
 * inmutable y su trigger bloquea cualquier modificación (SCRUM-42).
 */
public class EventoAuditoriaJdbcAdapter implements EventoAuditoriaRepositoryPort {

    private static final String COLUMNAS = "id, accion, actor_id, entidad_id, ocurrido_en, trace_id";

    private static final RowMapper<EventoAuditoria> MAPEO = (rs, i) -> new EventoAuditoria(
            rs.getLong("id"),
            rs.getString("accion"),
            rs.getObject("actor_id", UUID.class),
            rs.getString("entidad_id"),
            rs.getTimestamp("ocurrido_en").toInstant(),
            rs.getString("trace_id"));

    private final JdbcTemplate jdbc;

    public EventoAuditoriaJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public PaginaEventosAuditoria listar(FiltroEventosAuditoria filtro) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> parametros = new ArrayList<>();
        if (filtro.tipo() != null) {
            where.append(" AND accion = ?");
            parametros.add(filtro.tipo());
        }
        if (filtro.referenciaId() != null) {
            where.append(" AND entidad_id = ?");
            parametros.add(filtro.referenciaId());
        }
        if (filtro.desde() != null) {
            where.append(" AND ocurrido_en >= ?");
            parametros.add(Timestamp.from(filtro.desde()));
        }
        if (filtro.hastaExclusivo() != null) {
            where.append(" AND ocurrido_en < ?");
            parametros.add(Timestamp.from(filtro.hastaExclusivo()));
        }

        Long total = jdbc.queryForObject("SELECT count(*) FROM auditoria_evento" + where, Long.class,
                parametros.toArray());
        List<Object> conPagina = new ArrayList<>(parametros);
        conPagina.add(filtro.tamano());
        conPagina.add(filtro.desplazamiento());
        List<EventoAuditoria> contenido = jdbc.query("SELECT " + COLUMNAS + " FROM auditoria_evento" + where
                        + " ORDER BY ocurrido_en DESC, id DESC LIMIT ? OFFSET ?",
                MAPEO, conPagina.toArray());
        return new PaginaEventosAuditoria(contenido, filtro.pagina(), filtro.tamano(),
                total == null ? 0 : total);
    }
}
