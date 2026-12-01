package co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.propuestas.application.port.out.PropuestasRepositoryPort;
import co.edu.udistrital.accionesud.propuestas.domain.model.EstadoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.EventoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.OrdenPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.Propuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.TipoActor;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Propuestas sobre {@code propuesta_orden}, sus órdenes y su historial (V14 y V21, SCRUM-53). */
public class PropuestasJdbcAdapter implements PropuestasRepositoryPort {

    private static final String PROPUESTA = """
            SELECT p.id, p.asignacion_id, (a.finalizada_en IS NULL) AS relacion_vigente,
                   a.inversionista_id, trim(concat_ws(' ', ui.nombre, ui.apellido)) AS cliente_nombre,
                   a.comisionista_id, trim(concat_ws(' ', uc.nombre, uc.apellido)) AS comisionista_nombre,
                   p.estrategia_id, e.nombre AS estrategia_nombre, p.titulo, p.nota, p.estado, p.motivo_rechazo,
                   p.creada_en, p.vence_en, p.actualizada_en
            FROM propuesta_orden p
            JOIN asignacion_comisionista a ON a.id = p.asignacion_id
            JOIN usuario ui ON ui.id = a.inversionista_id
            JOIN usuario uc ON uc.id = a.comisionista_id
            LEFT JOIN estrategia_cliente e ON e.id = p.estrategia_id
            """;

    /** Estado efectivo para filtrar: una vigente con la fecha cumplida cuenta como VENCIDA. */
    private static final String ESTADO_EFECTIVO = """
            CASE WHEN p.estado IN ('PENDIENTE_APROBACION', 'APROBADA') AND p.vence_en <= ?
                 THEN 'VENCIDA' ELSE p.estado END""";

    private final JdbcTemplate jdbc;

    public PropuestasJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<UUID> asignacionVigente(UUID comisionistaId, UUID clienteId) {
        return jdbc.query("""
                SELECT id FROM asignacion_comisionista
                WHERE comisionista_id = ? AND inversionista_id = ? AND finalizada_en IS NULL
                """, (rs, i) -> rs.getObject("id", UUID.class), comisionistaId, clienteId).stream().findFirst();
    }

    @Override
    public boolean estrategiaActivaDe(UUID asignacionId, UUID estrategiaId) {
        Integer total = jdbc.queryForObject("""
                SELECT count(*) FROM estrategia_cliente WHERE id = ? AND asignacion_id = ? AND activa
                """, Integer.class, estrategiaId, asignacionId);
        return total != null && total > 0;
    }

    @Override
    public boolean existeAccion(String ticker) {
        Integer total = jdbc.queryForObject("SELECT count(*) FROM accion WHERE ticker = ?", Integer.class, ticker);
        return total != null && total > 0;
    }

    @Override
    public void guardar(Propuesta propuesta) {
        jdbc.update("""
                INSERT INTO propuesta_orden (id, asignacion_id, estrategia_id, titulo, nota, estado,
                                             creada_en, vence_en, actualizada_en)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, propuesta.id(), propuesta.asignacionId(), propuesta.estrategiaId(), propuesta.titulo(),
                propuesta.nota(), propuesta.estado().name(), Timestamp.from(propuesta.creadaEn()),
                Timestamp.from(propuesta.venceEn()), Timestamp.from(propuesta.actualizadaEn()));
        for (OrdenPropuesta o : propuesta.ordenes()) {
            jdbc.update("""
                    INSERT INTO propuesta_orden_item (id, propuesta_id, accion_id, tipo_orden_id, lado, cantidad,
                                                      precio_limite, posicion)
                    VALUES (?, ?, (SELECT id FROM accion WHERE ticker = ?),
                            (SELECT id FROM tipo_orden WHERE nombre = ?), ?, ?, ?, ?)
                    """, o.id(), propuesta.id(), o.ticker(), o.tipo().name(), o.lado().name(), o.cantidad(),
                    o.precioLimite(), o.posicion());
        }
    }

    @Override
    public void registrarEvento(UUID propuestaId, EventoPropuesta evento) {
        jdbc.update("""
                INSERT INTO propuesta_orden_historial (propuesta_id, estado, actor_tipo, actor_id, motivo,
                                                       registrado_en)
                VALUES (?, ?, ?, ?, ?, ?)
                """, propuestaId, evento.estado().name(), evento.actorTipo().name(), evento.actorId(),
                evento.motivo(), Timestamp.from(evento.fecha()));
    }

    @Override
    public Optional<Propuesta> buscar(UUID propuestaId) {
        return conOrdenes(jdbc.query(PROPUESTA + " WHERE p.id = ?", this::propuesta, propuestaId))
                .stream().findFirst();
    }

    @Override
    public Optional<Propuesta> bloquear(UUID propuestaId) {
        List<UUID> bloqueada = jdbc.query("SELECT id FROM propuesta_orden WHERE id = ? FOR UPDATE",
                (rs, i) -> rs.getObject("id", UUID.class), propuestaId);
        return bloqueada.isEmpty() ? Optional.empty() : buscar(propuestaId);
    }

    @Override
    public void cambiarEstado(UUID propuestaId, EstadoPropuesta estado, String motivoRechazo, Instant en) {
        Timestamp momento = Timestamp.from(en);
        jdbc.update("""
                UPDATE propuesta_orden
                SET estado = ?, motivo_rechazo = coalesce(?, motivo_rechazo), actualizada_en = ?,
                    respondida_en = CASE WHEN ? IN ('APROBADA', 'RECHAZADA') THEN ? ELSE respondida_en END,
                    firmada_en = CASE WHEN ? = 'FIRMADA' THEN ? ELSE firmada_en END
                WHERE id = ?
                """, estado.name(), motivoRechazo, momento, estado.name(), momento, estado.name(), momento,
                propuestaId);
    }

    @Override
    public void asignarOrden(UUID itemId, UUID ordenId) {
        jdbc.update("UPDATE propuesta_orden_item SET creada_orden_id = ? WHERE id = ?", ordenId, itemId);
    }

    @Override
    public List<EventoPropuesta> historial(UUID propuestaId) {
        return jdbc.query("""
                SELECT estado, registrado_en, actor_tipo, actor_id, motivo
                FROM propuesta_orden_historial WHERE propuesta_id = ? ORDER BY id
                """, (rs, i) -> new EventoPropuesta(EstadoPropuesta.valueOf(rs.getString("estado")),
                instante(rs, "registrado_en"), TipoActor.valueOf(rs.getString("actor_tipo")),
                rs.getObject("actor_id", UUID.class), rs.getString("motivo")), propuestaId);
    }

    @Override
    public Pagina<Propuesta> deInversionista(UUID inversionistaId, EstadoPropuesta estado, Instant ahora,
                                             int pagina, int tamano) {
        List<Object> argumentos = new ArrayList<>();
        StringBuilder filtros = new StringBuilder(" WHERE a.inversionista_id = ?");
        argumentos.add(inversionistaId);
        return paginar(filtros, argumentos, estado, ahora, pagina, tamano);
    }

    @Override
    public Pagina<Propuesta> deComisionista(UUID comisionistaId, UUID clienteId, EstadoPropuesta estado,
                                            Instant ahora, int pagina, int tamano) {
        List<Object> argumentos = new ArrayList<>();
        StringBuilder filtros = new StringBuilder(" WHERE a.comisionista_id = ? AND a.finalizada_en IS NULL");
        argumentos.add(comisionistaId);
        if (clienteId != null) {
            filtros.append(" AND a.inversionista_id = ?");
            argumentos.add(clienteId);
        }
        return paginar(filtros, argumentos, estado, ahora, pagina, tamano);
    }

    @Override
    public List<UUID> bloquearVencidas(Instant ahora, int limite) {
        return jdbc.query("""
                SELECT id FROM propuesta_orden
                WHERE estado IN ('PENDIENTE_APROBACION', 'APROBADA') AND vence_en <= ?
                ORDER BY vence_en
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """, (rs, i) -> rs.getObject("id", UUID.class), Timestamp.from(ahora), limite);
    }

    // ------------------------------------------------------------------ apoyo

    private Pagina<Propuesta> paginar(StringBuilder filtros, List<Object> argumentos, EstadoPropuesta estado,
                                      Instant ahora, int pagina, int tamano) {
        if (estado != null) {
            filtros.append(" AND ").append(ESTADO_EFECTIVO).append(" = ?");
            argumentos.add(Timestamp.from(ahora));
            argumentos.add(estado.name());
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM (" + PROPUESTA + filtros + ") t", Long.class,
                argumentos.toArray());
        List<Object> conPagina = new ArrayList<>(argumentos);
        conPagina.add(tamano);
        conPagina.add((long) pagina * tamano);
        List<Propuesta> propuestas = conOrdenes(jdbc.query(PROPUESTA + filtros
                + " ORDER BY p.creada_en DESC, p.id LIMIT ? OFFSET ?", this::propuesta, conPagina.toArray()));
        return Pagina.de(propuestas, pagina, tamano, total == null ? 0 : total);
    }

    /** Carga las órdenes de todas las propuestas con una sola consulta. */
    private List<Propuesta> conOrdenes(List<Propuesta> propuestas) {
        if (propuestas.isEmpty()) {
            return propuestas;
        }
        String marcadores = String.join(", ", Collections.nCopies(propuestas.size(), "?"));
        Map<UUID, List<OrdenPropuesta>> porPropuesta = new LinkedHashMap<>();
        jdbc.query("""
                SELECT i.propuesta_id, i.id, i.posicion, ac.ticker, t.nombre AS tipo, i.lado, i.cantidad,
                       i.precio_limite, i.creada_orden_id
                FROM propuesta_orden_item i
                JOIN accion ac ON ac.id = i.accion_id
                JOIN tipo_orden t ON t.id = i.tipo_orden_id
                WHERE i.propuesta_id IN (%s)
                ORDER BY i.posicion, i.id
                """.formatted(marcadores), (ResultSet rs) -> {
            porPropuesta.computeIfAbsent(rs.getObject("propuesta_id", UUID.class), k -> new ArrayList<>())
                    .add(new OrdenPropuesta(rs.getObject("id", UUID.class), rs.getInt("posicion"),
                            rs.getString("ticker"), LadoOrden.valueOf(rs.getString("lado")),
                            TipoOrden.valueOf(rs.getString("tipo")), rs.getInt("cantidad"),
                            rs.getBigDecimal("precio_limite"), rs.getObject("creada_orden_id", UUID.class)));
        }, propuestas.stream().map(Propuesta::id).toArray());
        return propuestas.stream().map(p -> new Propuesta(p.id(), p.asignacionId(), p.relacionVigente(),
                p.clienteId(), p.clienteNombre(), p.comisionistaId(), p.comisionistaNombre(), p.estrategiaId(),
                p.estrategiaNombre(), p.titulo(), p.nota(), p.estado(), p.motivoRechazo(),
                porPropuesta.getOrDefault(p.id(), List.of()), p.creadaEn(), p.venceEn(), p.actualizadaEn()))
                .toList();
    }

    private Propuesta propuesta(ResultSet rs, int fila) throws SQLException {
        return new Propuesta(rs.getObject("id", UUID.class), rs.getObject("asignacion_id", UUID.class),
                rs.getBoolean("relacion_vigente"), rs.getObject("inversionista_id", UUID.class),
                rs.getString("cliente_nombre"), rs.getObject("comisionista_id", UUID.class),
                rs.getString("comisionista_nombre"), rs.getObject("estrategia_id", UUID.class),
                rs.getString("estrategia_nombre"), rs.getString("titulo"), rs.getString("nota"),
                EstadoPropuesta.valueOf(rs.getString("estado")), rs.getString("motivo_rechazo"), List.of(),
                instante(rs, "creada_en"), instante(rs, "vence_en"), instante(rs, "actualizada_en"));
    }

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        Timestamp valor = rs.getTimestamp(columna);
        return valor == null ? null : valor.toInstant();
    }
}
