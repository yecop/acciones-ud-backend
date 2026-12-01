package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.domain.exception.CuentaNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesConsultaPort;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoCancelableException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * Consultas de lectura y cancelación de órdenes contra PostgreSQL con {@link JdbcTemplate},
 * en el mismo estilo que {@link OrdenesJdbcAdapter}. {@code actualizadaEn} se deriva del último
 * cambio de estado registrado en {@code orden_historial_estado}.
 */
public class OrdenesConsultaJdbcAdapter implements OrdenesConsultaPort {

    /** Estados en los que una orden todavía puede cancelarse: PENDIENTE (1) y EN_REVISION (8). */
    private static final int ESTADO_PENDIENTE = 1;
    private static final int ESTADO_EN_REVISION = 8;
    private static final int ESTADO_CANCELADA = 5;

    private final JdbcTemplate jdbc;

    public OrdenesConsultaJdbcAdapter(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    private static final String SELECT_RESUMEN = """
            SELECT o.id, a.ticker, o.lado, t.nombre AS tipo, o.cantidad, o.precio_limite, o.precio_stop,
                   o.precio_referencia, o.monto_reservado, e.nombre AS estado, o.encolada, o.creada_en,
                   COALESCE((SELECT max(h.fecha) FROM orden_historial_estado h WHERE h.orden_id=o.id),
                            o.creada_en) AS actualizada_en
            FROM orden o
            JOIN accion a ON a.id=o.accion_id
            JOIN tipo_orden t ON t.id=o.tipo_orden_id
            JOIN estado_orden e ON e.id=o.estado_orden_id
            """;

    @Override
    public PaginaOrdenes listar(UUID inversionistaId, FiltroOrdenes filtro) {
        UUID cuentaId = cuentaDe(inversionistaId);
        int pagina = Math.max(0, filtro.pagina());
        int tamano = filtro.tamano() <= 0 ? 20 : filtro.tamano();

        StringBuilder where = new StringBuilder(" WHERE o.cuenta_id=?");
        List<Object> args = new ArrayList<>();
        args.add(cuentaId);
        if (filtro.estado() != null && !filtro.estado().isBlank()) {
            where.append(" AND upper(e.nombre)=upper(?)");
            args.add(filtro.estado().trim());
        }
        if (filtro.ticker() != null && !filtro.ticker().isBlank()) {
            where.append(" AND upper(a.ticker)=upper(?)");
            args.add(filtro.ticker().trim());
        }
        if (filtro.lado() != null) {
            where.append(" AND o.lado=?");
            args.add(filtro.lado().name());
        }
        if (filtro.desde() != null) {
            where.append(" AND o.creada_en>=?");
            args.add(Timestamp.from(filtro.desde()));
        }
        if (filtro.hasta() != null) {
            where.append(" AND o.creada_en<=?");
            args.add(Timestamp.from(filtro.hasta()));
        }

        Long total = jdbc.queryForObject("SELECT count(*) FROM orden o JOIN accion a ON a.id=o.accion_id "
                + "JOIN estado_orden e ON e.id=o.estado_orden_id" + where, Long.class, args.toArray());
        long totalElementos = total == null ? 0L : total;

        List<Object> paginados = new ArrayList<>(args);
        paginados.add(tamano);
        paginados.add((long) pagina * tamano);
        List<OrdenResumen> contenido = jdbc.query(SELECT_RESUMEN + where
                + " ORDER BY o.creada_en DESC LIMIT ? OFFSET ?", RESUMEN_MAPPER, paginados.toArray());

        int totalPaginas = (int) ((totalElementos + tamano - 1) / tamano);
        return new PaginaOrdenes(contenido, pagina, tamano, totalElementos, totalPaginas);
    }

    @Override
    public Optional<OrdenResumen> buscarPorId(UUID inversionistaId, UUID ordenId) {
        UUID cuentaId = cuentaDe(inversionistaId);
        return jdbc.query(SELECT_RESUMEN + " WHERE o.id=? AND o.cuenta_id=?",
                RESUMEN_MAPPER, ordenId, cuentaId).stream().findFirst();
    }

    @Override
    public List<EntradaHistorialOrden> historial(UUID inversionistaId, UUID ordenId) {
        UUID cuentaId = cuentaDe(inversionistaId);
        return jdbc.query("""
                SELECT e.nombre AS estado, h.fecha, h.cambiado_por_id, h.motivo, h.precio_referencia,
                       h.precio_bid, h.precio_ask, h.trace_id
                FROM orden_historial_estado h
                JOIN orden o ON o.id=h.orden_id
                JOIN estado_orden e ON e.id=h.estado_orden_id
                WHERE h.orden_id=? AND o.cuenta_id=?
                ORDER BY h.fecha ASC, h.id ASC
                """, HISTORIAL_MAPPER, ordenId, cuentaId);
    }

    @Override
    public OrdenResumen cancelar(UUID inversionistaId, UUID actorId, UUID ordenId, String traceId) {
        UUID cuentaId = cuentaDe(inversionistaId);
        var datos = jdbc.query("""
                SELECT o.estado_orden_id, o.lado, o.cantidad, o.accion_id, o.monto_reservado,
                       o.precio_referencia
                FROM orden o WHERE o.id=? AND o.cuenta_id=? FOR UPDATE
                """, (rs, i) -> new Object[] { rs.getInt("estado_orden_id"), rs.getString("lado"),
                        rs.getInt("cantidad"), rs.getInt("accion_id"), rs.getBigDecimal("monto_reservado"),
                        rs.getBigDecimal("precio_referencia") }, ordenId, cuentaId)
                .stream().findFirst()
                .orElseThrow(() -> new OrdenNoEncontradaException(ordenId));

        int estadoActual = (int) datos[0];
        if (estadoActual != ESTADO_PENDIENTE && estadoActual != ESTADO_EN_REVISION) {
            throw new OrdenNoCancelableException(nombreEstado(estadoActual));
        }
        LadoOrden lado = LadoOrden.valueOf((String) datos[1]);
        int cantidad = (int) datos[2];
        int accionId = (int) datos[3];
        BigDecimal montoReservado = (BigDecimal) datos[4];
        BigDecimal referencia = (BigDecimal) datos[5];
        Instant ahora = Instant.now();

        jdbc.update("UPDATE orden SET estado_orden_id=? WHERE id=?", ESTADO_CANCELADA, ordenId);

        if (lado == LadoOrden.COMPRA) {
            liberarFondos(cuentaId, montoReservado);
        } else {
            liberarAcciones(cuentaId, accionId, cantidad);
        }

        jdbc.update("""
                INSERT INTO orden_historial_estado(orden_id, estado_orden_id, cambiado_por_id, motivo,
                    fecha, precio_referencia, precio_observado_en, trace_id)
                VALUES (?, ?, ?, 'Cancelada por el usuario', ?, ?, ?, ?)
                """, ordenId, ESTADO_CANCELADA, actorId, Timestamp.from(ahora),
                referencia == null ? BigDecimal.ZERO : referencia, Timestamp.from(ahora), traceId);

        return buscarPorId(inversionistaId, ordenId).orElseThrow(() -> new OrdenNoEncontradaException(ordenId));
    }

    private void liberarFondos(UUID cuentaId, BigDecimal monto) {
        if (monto == null || monto.signum() <= 0) return;
        jdbc.update("""
                UPDATE cuenta_corretaje SET saldo_disponible=saldo_disponible+?, saldo_reservado=saldo_reservado-?
                WHERE id=?
                """, monto, monto, cuentaId);
    }

    private void liberarAcciones(UUID cuentaId, int accionId, int cantidad) {
        jdbc.update("""
                UPDATE posicion SET cantidad_reservada=cantidad_reservada-?
                WHERE cuenta_id=? AND accion_id=?
                """, cantidad, cuentaId, accionId);
    }

    private UUID cuentaDe(UUID inversionistaId) {
        return jdbc.query("SELECT id FROM cuenta_corretaje WHERE inversionista_id=?",
                (rs, i) -> rs.getObject(1, UUID.class), inversionistaId).stream().findFirst()
                .orElseThrow(CuentaNoEncontradaException::new);
    }

    private String nombreEstado(int estadoId) {
        return jdbc.query("SELECT nombre FROM estado_orden WHERE id=?",
                (rs, i) -> rs.getString(1), estadoId).stream().findFirst().orElse(String.valueOf(estadoId));
    }

    private static final RowMapper<OrdenResumen> RESUMEN_MAPPER = (ResultSet rs, int i) -> new OrdenResumen(
            rs.getObject("id", UUID.class),
            rs.getString("ticker"),
            LadoOrden.valueOf(rs.getString("lado")),
            rs.getString("tipo"),
            rs.getInt("cantidad"),
            rs.getBigDecimal("precio_limite"),
            rs.getBigDecimal("precio_stop"),
            rs.getBigDecimal("precio_referencia"),
            rs.getBigDecimal("monto_reservado"),
            rs.getString("estado"),
            rs.getBoolean("encolada"),
            instante(rs, "creada_en"),
            instante(rs, "actualizada_en"));

    private static final RowMapper<EntradaHistorialOrden> HISTORIAL_MAPPER = (ResultSet rs, int i) ->
            new EntradaHistorialOrden(
                    rs.getString("estado"),
                    instante(rs, "fecha"),
                    rs.getObject("cambiado_por_id", UUID.class),
                    rs.getString("motivo"),
                    rs.getBigDecimal("precio_referencia"),
                    rs.getBigDecimal("precio_bid"),
                    rs.getBigDecimal("precio_ask"),
                    rs.getString("trace_id"));

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        Timestamp ts = rs.getTimestamp(columna);
        return ts == null ? null : ts.toInstant();
    }
}
