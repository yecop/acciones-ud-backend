package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Acceso SQL para la cola durable de despacho; enviada_a_mercado_en coordina el lease.
 * La cola son las órdenes con {@code despacho_pendiente}: MARKET/LIMIT recién creadas (con el mercado
 * abierto o encoladas para la apertura) y condicionales ya activadas (estado 12).
 */
public class OrdenProgramadaJdbcAdapter implements OrdenProgramadaPort {

    private final JdbcTemplate jdbc;

    private final LiquidacionOrdenJdbc liquidacion;

    public OrdenProgramadaJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.liquidacion = new LiquidacionOrdenJdbc(jdbc);
    }

    @Override
    public List<OrdenProgramada> listarPendientes() {
        return jdbc.query("""
                SELECT o.id, o.estado_orden_id, o.cuenta_id, o.accion_id, o.creada_por_id, a.ticker, m.codigo AS mercado,
                       o.lado, o.cantidad, t.nombre AS tipo, o.precio_limite, o.precio_stop,
                       o.precio_referencia, o.programada_para, o.trace_id
                FROM orden o
                JOIN accion a ON a.id=o.accion_id
                JOIN mercado m ON m.id=a.mercado_id
                JOIN tipo_orden t ON t.id=o.tipo_orden_id
                WHERE o.despacho_pendiente=TRUE AND o.estado_orden_id IN (1, 2, 12)
                ORDER BY o.programada_para NULLS FIRST, o.creada_en, o.id
                """, (rs, fila) -> new OrdenProgramada(
                rs.getObject("id", UUID.class), rs.getInt("estado_orden_id"),
                rs.getObject("cuenta_id", UUID.class),
                rs.getInt("accion_id"), rs.getObject("creada_por_id", UUID.class),
                rs.getString("ticker"), rs.getString("mercado"),
                OrdenBroker.Lado.valueOf(rs.getString("lado")), rs.getInt("cantidad"),
                OrdenBroker.Tipo.valueOf(rs.getString("tipo")), rs.getBigDecimal("precio_limite"),
                rs.getBigDecimal("precio_stop"), rs.getBigDecimal("precio_referencia"),
                rs.getTimestamp("programada_para") == null ? null
                        : rs.getTimestamp("programada_para").toInstant(), rs.getString("trace_id")));
    }

    @Override
    public void reprogramar(UUID ordenId, Instant programadaPara, String traceId) {
        Timestamp fecha = timestamp(programadaPara);
        List<Marca> cambiadas = jdbc.query("""
                UPDATE orden SET programada_para=?
                WHERE id=? AND despacho_pendiente=TRUE AND estado_orden_id IN (1, 2, 12)
                  AND programada_para IS DISTINCT FROM ?
                RETURNING estado_orden_id, COALESCE(precio_referencia, 0) AS precio_referencia
                """, (rs, fila) -> new Marca(rs.getInt("estado_orden_id"),
                rs.getBigDecimal("precio_referencia")), fecha, ordenId, fecha);
        if (!cambiadas.isEmpty()) {
            historial(ordenId, cambiadas.get(0), "Horario de apertura reevaluado", traceId);
        }
    }

    @Override
    public boolean reclamar(UUID ordenId, Instant programadaEsperada, Instant reclamarDespuesDe,
                             Instant marcaDespacho, String traceId) {
        Timestamp esperada = timestamp(programadaEsperada);
        Timestamp umbral = timestamp(reclamarDespuesDe);
        Timestamp marca = timestamp(marcaDespacho);
        List<Marca> reclamadas = jdbc.query("""
                UPDATE orden SET enviada_a_mercado_en=?, estado_orden_id=2
                WHERE id=? AND despacho_pendiente=TRUE AND estado_orden_id IN (1, 2, 12)
                  AND programada_para IS NOT DISTINCT FROM ?
                  AND (enviada_a_mercado_en IS NULL OR enviada_a_mercado_en<=?)
                RETURNING estado_orden_id, COALESCE(precio_referencia, 0) AS precio_referencia
                """, (rs, fila) -> new Marca(rs.getInt("estado_orden_id"),
                rs.getBigDecimal("precio_referencia")), marca, ordenId, esperada, umbral);
        if (reclamadas.isEmpty()) return false;
        historial(ordenId, reclamadas.get(0), "Orden programada reclamada para despacho", traceId);
        return true;
    }

    @Override
    public boolean completar(UUID ordenId, Instant marcaDespacho, Integer estadoFinalId, String traceId) {
        List<Marca> completadas = jdbc.query("""
                UPDATE orden SET encolada=FALSE, despacho_pendiente=FALSE, programada_para=NULL,
                                 estado_orden_id=COALESCE(?, estado_orden_id)
                WHERE id=? AND despacho_pendiente=TRUE AND estado_orden_id<>5 AND enviada_a_mercado_en=?
                RETURNING estado_orden_id, COALESCE(precio_referencia, 0) AS precio_referencia
                """, (rs, fila) -> new Marca(rs.getInt("estado_orden_id"),
                rs.getBigDecimal("precio_referencia")), estadoFinalId, ordenId, timestamp(marcaDespacho));
        if (completadas.isEmpty()) return false;
        historial(ordenId, completadas.get(0), "Orden programada despachada", traceId);
        liquidarSiCorresponde(ordenId, completadas.get(0).estadoId(), traceId);
        return true;
    }

    @Override
    public void reintentar(UUID ordenId, Instant marcaDespacho, Instant reintentarEn, String traceId) {
        List<Marca> reintentadas = jdbc.query("""
                UPDATE orden SET despacho_pendiente=(estado_orden_id IN (1, 2)),
                                 programada_para=CASE WHEN estado_orden_id IN (1, 2) THEN CAST(? AS TIMESTAMPTZ) ELSE NULL END
                WHERE id=? AND despacho_pendiente=TRUE AND estado_orden_id<>5 AND enviada_a_mercado_en=?
                RETURNING estado_orden_id, COALESCE(precio_referencia, 0) AS precio_referencia
                """, (rs, fila) -> new Marca(rs.getInt("estado_orden_id"),
                rs.getBigDecimal("precio_referencia")), timestamp(reintentarEn), ordenId,
                timestamp(marcaDespacho));
        if (!reintentadas.isEmpty()) {
            historial(ordenId, reintentadas.get(0), "Despacho temporalmente fallido; se reintentará", traceId);
        }
    }

    /**
     * Broker simulado e internacional: el estado final llega aquí (Alpaca liquida en su propio
     * adaptador al sincronizar). La ejecución sale de la transacción registrada; si el broker
     * simulado no dejó una, se toma la orden completa al precio de referencia.
     */
    private void liquidarSiCorresponde(UUID ordenId, int estadoId, String traceId) {
        boolean finalizada = LiquidacionOrdenJdbc.esFinal(estadoId);
        if (!finalizada && estadoId != 4) return;
        List<Object[]> transaccion = jdbc.query(
                "SELECT cantidad_ejecutada, precio_ejecucion FROM transaccion WHERE orden_id=?",
                (rs, i) -> new Object[]{rs.getInt(1), rs.getBigDecimal(2)}, ordenId);
        int cantidad = 0;
        BigDecimal precio = null;
        if (!transaccion.isEmpty()) {
            cantidad = (int) transaccion.get(0)[0];
            precio = (BigDecimal) transaccion.get(0)[1];
        } else if (estadoId == 11) {
            Object[] orden = jdbc.queryForObject(
                    "SELECT cantidad, precio_referencia FROM orden WHERE id=?",
                    (rs, i) -> new Object[]{rs.getInt(1), rs.getBigDecimal(2)}, ordenId);
            cantidad = (int) orden[0];
            precio = (BigDecimal) orden[1];
        }
        liquidacion.liquidar(ordenId, cantidad, precio, finalizada, traceId, Instant.now());
    }

    private void historial(UUID ordenId, Marca marca, String motivo, String traceId) {
        jdbc.update("""
                INSERT INTO orden_historial_estado(orden_id, estado_orden_id, motivo, fecha,
                    precio_referencia, precio_observado_en, trace_id)
                VALUES (?, ?, ?, now(), ?, now(), ?)
                """, ordenId, marca.estadoId(), motivo, marca.precioReferencia(), traceId);
    }

    private static Timestamp timestamp(Instant instante) {
        return instante == null ? null : Timestamp.from(instante);
    }

    private record Marca(int estadoId, BigDecimal precioReferencia) { }
}
