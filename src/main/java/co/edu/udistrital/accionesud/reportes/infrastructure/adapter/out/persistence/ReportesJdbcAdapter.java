package co.edu.udistrital.accionesud.reportes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesRepositoryPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** Consultas PostgreSQL de reportes. Cada categoría se agrega separada para no multiplicar filas. */
public class ReportesJdbcAdapter implements ReportesRepositoryPort {
    private static final BigDecimal CERO = new BigDecimal("0.00");
    private static final int DINERO = 2;
    private static final String FECHA_EVENTO_MOVIMIENTO = "CASE WHEN estado='COMPLETADO' "
            + "THEN coalesce(completado_en,creado_en) ELSE creado_en END";
    private final JdbcTemplate jdbc;

    public ReportesJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<UUID> cuentaDelInversionista(UUID inversionistaId) {
        return jdbc.query("SELECT id FROM cuenta_corretaje WHERE inversionista_id = ?",
                (rs, n) -> rs.getObject(1, UUID.class), inversionistaId).stream().findFirst();
    }

    @Override
    public Optional<UUID> cuentaDelCliente(UUID clienteId) {
        return cuentaDelInversionista(clienteId);
    }

    @Override
    public Map<String, Object> generar(UUID cuentaId, UUID comisionistaId, Instant desde, Instant hasta,
                                       int pagina, int tamano) {
        long offset = Math.multiplyExact((long) pagina, tamano);
        var respuesta = new LinkedHashMap<String, Object>();
        var dias = new TreeMap<LocalDate, Dia>();
        respuesta.put("ordenes", ordenes(cuentaId, desde, hasta, pagina, tamano, offset, dias));
        respuesta.put("transacciones", transacciones(cuentaId, desde, hasta, pagina, tamano, offset, dias));
        respuesta.put("comisiones", comisiones(cuentaId, comisionistaId, desde, hasta, pagina, tamano, offset, dias));
        respuesta.put("movimientos", movimientos(cuentaId, desde, hasta, pagina, tamano, offset, dias));
        Map<String, Object> pnl = pnl(cuentaId, desde, hasta, dias);
        respuesta.put("gananciaPerdidaRealizada", pnl);
        respuesta.put("resumenPorDia", dias.values().stream().map(Dia::respuesta).toList());
        return respuesta;
    }

    private Map<String, Object> ordenes(UUID cuentaId, Instant desde, Instant hasta, int pagina, int tamano,
                                        long offset, TreeMap<LocalDate, Dia> dias) {
        var estados = new LinkedHashMap<String, Long>();
        jdbc.query("""
                SELECT eo.nombre estado, count(*) cantidad
                FROM orden o JOIN estado_orden eo ON eo.id=o.estado_orden_id
                WHERE o.cuenta_id=? AND o.creada_en>=? AND o.creada_en<?
                GROUP BY eo.nombre ORDER BY eo.nombre
                """, (RowCallbackHandler) rs -> estados.put(rs.getString("estado"), rs.getLong("cantidad")), cuentaId,
                ts(desde), ts(hasta));
        jdbc.query("""
                SELECT (o.creada_en AT TIME ZONE 'UTC')::date fecha, count(*) cantidad
                FROM orden o WHERE o.cuenta_id=? AND o.creada_en>=? AND o.creada_en<?
                GROUP BY fecha
                """, (RowCallbackHandler) rs -> dia(dias, rs.getObject("fecha", LocalDate.class)).ordenes = rs.getLong("cantidad"),
                cuentaId, ts(desde), ts(hasta));
        long total = estados.values().stream().mapToLong(Long::longValue).sum();
        List<Map<String, Object>> registros = jdbc.query("""
                SELECT o.id, o.creada_en fecha, a.ticker, o.lado, t.nombre tipo, e.nombre estado,
                       o.cantidad, o.precio_limite, o.precio_stop
                FROM orden o JOIN accion a ON a.id=o.accion_id
                JOIN tipo_orden t ON t.id=o.tipo_orden_id
                JOIN estado_orden e ON e.id=o.estado_orden_id
                WHERE o.cuenta_id=? AND o.creada_en>=? AND o.creada_en<?
                ORDER BY o.creada_en, o.id LIMIT ? OFFSET ?
                """, (rs, n) -> row("id", rs.getObject("id", UUID.class), "fecha", instant(rs, "fecha"),
                "ticker", rs.getString("ticker"), "lado", rs.getString("lado"), "tipo", rs.getString("tipo"),
                "estado", rs.getString("estado"), "cantidad", rs.getInt("cantidad"),
                "precioLimite", decimal(rs.getBigDecimal("precio_limite")),
                "precioStop", decimal(rs.getBigDecimal("precio_stop"))), cuentaId, ts(desde), ts(hasta), tamano, offset);
        return grupo(total, estados, Map.of(), registros, pagina, tamano);
    }

    private Map<String, Object> transacciones(UUID cuentaId, Instant desde, Instant hasta, int pagina, int tamano,
                                              long offset, TreeMap<LocalDate, Dia> dias) {
        long total = contar("""
                SELECT count(*) FROM transaccion t JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND t.ejecutada_en>=? AND t.ejecutada_en<?
                """, cuentaId, desde, hasta);
        BigDecimal real = suma("""
                SELECT coalesce(sum(t.cantidad_ejecutada*t.precio_ejecucion),0)
                FROM transaccion t JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND t.ejecutada_en>=? AND t.ejecutada_en<? AND NOT t.simulada
                """, cuentaId, ts(desde), ts(hasta));
        BigDecimal simulada = suma("""
                SELECT coalesce(sum(t.cantidad_ejecutada*t.precio_ejecucion),0)
                FROM transaccion t JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND t.ejecutada_en>=? AND t.ejecutada_en<? AND t.simulada
                """, cuentaId, ts(desde), ts(hasta));
        jdbc.query("""
                SELECT (t.ejecutada_en AT TIME ZONE 'UTC')::date fecha, t.simulada,
                       count(*) cantidad, sum(t.cantidad_ejecutada*t.precio_ejecucion) volumen
                FROM transaccion t JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND t.ejecutada_en>=? AND t.ejecutada_en<?
                GROUP BY fecha, t.simulada
                """, rs -> {
            Dia d = dia(dias, rs.getObject("fecha", LocalDate.class));
            boolean sim = rs.getBoolean("simulada");
            long c = rs.getLong("cantidad");
            BigDecimal v = rs.getBigDecimal("volumen");
            d.transacciones += c;
            if (sim) d.volumenSimulado = d.volumenSimulado.add(v);
            else d.volumenReal = d.volumenReal.add(v);
        }, cuentaId, ts(desde), ts(hasta));
        List<Map<String, Object>> registros = jdbc.query("""
                SELECT t.id,t.ejecutada_en fecha,a.ticker,o.lado,t.cantidad_ejecutada cantidad,
                       t.precio_ejecucion precio,t.simulada,
                       CASE WHEN t.simulada THEN 0 ELSE coalesce(c.monto_total,0) END comision
                FROM transaccion t JOIN orden o ON o.id=t.orden_id JOIN accion a ON a.id=o.accion_id
                LEFT JOIN comision c ON c.transaccion_id=t.id
                WHERE o.cuenta_id=? AND t.ejecutada_en>=? AND t.ejecutada_en<?
                ORDER BY t.ejecutada_en,t.id LIMIT ? OFFSET ?
                """, (rs, n) -> row("id", rs.getObject("id", UUID.class), "fecha", instant(rs, "fecha"),
                "ticker", rs.getString("ticker"), "lado", rs.getString("lado"),
                "cantidad", rs.getInt("cantidad"), "precio", decimal(rs.getBigDecimal("precio")),
                "simulada", rs.getBoolean("simulada"), "comision", decimal(rs.getBigDecimal("comision"))),
                cuentaId, ts(desde), ts(hasta), tamano, offset);
        var agregados = row("volumenBrutoReal", decimal(real), "volumenBrutoSimulado", decimal(simulada));
        return grupo(total, Map.of(), agregados, registros, pagina, tamano);
    }

    private Map<String, Object> comisiones(UUID cuentaId, UUID comisionistaId, Instant desde, Instant hasta,
                                          int pagina, int tamano, long offset, TreeMap<LocalDate, Dia> dias) {
        boolean comisionista = comisionistaId != null;
        String whereOwner = comisionista ? " AND c.comisionista_id=?" : "";
        Object[] args = comisionista
                ? new Object[]{cuentaId, ts(desde), ts(hasta), comisionistaId}
                : new Object[]{cuentaId, ts(desde), ts(hasta)};
        String totalSql = """
                SELECT count(*) FROM comision c JOIN transaccion t ON t.id=c.transaccion_id
                JOIN orden o ON o.id=t.orden_id WHERE o.cuenta_id=? AND c.liquidada_en>=? AND c.liquidada_en<?
                """ + whereOwner;
        Long totalVal = jdbc.queryForObject(totalSql, Long.class, args);
        long total = totalVal == null ? 0 : totalVal;
        String sumColumn = comisionista ? "c.monto_comisionista" : "c.monto_total";
        BigDecimal monto = suma("""
                SELECT coalesce(sum(%s),0) FROM comision c JOIN transaccion t ON t.id=c.transaccion_id
                JOIN orden o ON o.id=t.orden_id WHERE o.cuenta_id=? AND c.liquidada_en>=? AND c.liquidada_en<? %s
                """.formatted(sumColumn, whereOwner), args);
        BigDecimal plataforma = comisionista ? CERO : suma("""
                SELECT coalesce(sum(c.monto_plataforma),0) FROM comision c
                JOIN transaccion t ON t.id=c.transaccion_id JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND c.liquidada_en>=? AND c.liquidada_en<?
                """, cuentaId, ts(desde), ts(hasta));
        BigDecimal comParte = comisionista ? monto : suma("""
                SELECT coalesce(sum(c.monto_comisionista),0) FROM comision c
                JOIN transaccion t ON t.id=c.transaccion_id JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND c.liquidada_en>=? AND c.liquidada_en<?
                """, cuentaId, ts(desde), ts(hasta));
        String dailySql = """
                SELECT (c.liquidada_en AT TIME ZONE 'UTC')::date fecha, sum(%s) monto
                FROM comision c JOIN transaccion t ON t.id=c.transaccion_id JOIN orden o ON o.id=t.orden_id
                WHERE o.cuenta_id=? AND c.liquidada_en>=? AND c.liquidada_en<? %s GROUP BY fecha
                """.formatted(sumColumn, whereOwner);
        jdbc.query(dailySql, (RowCallbackHandler) rs -> dia(dias, rs.getObject("fecha", LocalDate.class)).comisiones =
                rs.getBigDecimal("monto"), args);
        String registroSql = """
                SELECT c.transaccion_id id,c.liquidada_en fecha,a.ticker,c.porcentaje,
                       %s monto_total,%s monto_plataforma,%s monto_comisionista
                FROM comision c JOIN transaccion t ON t.id=c.transaccion_id
                JOIN orden o ON o.id=t.orden_id JOIN accion a ON a.id=o.accion_id
                WHERE o.cuenta_id=? AND c.liquidada_en>=? AND c.liquidada_en<? %s
                ORDER BY c.liquidada_en,c.transaccion_id LIMIT ? OFFSET ?
                """.formatted(sumColumn, comisionista ? "0" : "c.monto_plataforma",
                comisionista ? "c.monto_comisionista" : "c.monto_comisionista", whereOwner);
        List<Object> pageArgs = new ArrayList<>(List.of(args));
        pageArgs.add(tamano); pageArgs.add(offset);
        List<Map<String, Object>> registros = jdbc.query(registroSql,
                (rs, n) -> row("id", rs.getObject("id", UUID.class), "fecha", instant(rs, "fecha"),
                        "ticker", rs.getString("ticker"), "porcentaje", decimal(rs.getBigDecimal("porcentaje")),
                        "total", decimal(rs.getBigDecimal("monto_total")),
                        "plataforma", decimal(rs.getBigDecimal("monto_plataforma")),
                        "comisionista", decimal(rs.getBigDecimal("monto_comisionista"))), pageArgs.toArray());
        return grupo(total, Map.of(), row("total", decimal(monto), "plataforma", decimal(plataforma),
                "comisionista", decimal(comParte)), registros, pagina, tamano);
    }

    private Map<String, Object> movimientos(UUID cuentaId, Instant desde, Instant hasta, int pagina, int tamano,
                                            long offset, TreeMap<LocalDate, Dia> dias) {
        var estados = new LinkedHashMap<String, Long>();
        jdbc.query("""
                SELECT estado,count(*) cantidad FROM movimiento_fondos
                WHERE cuenta_id=? AND %s>=? AND %s<?
                GROUP BY estado ORDER BY estado
                """.formatted(FECHA_EVENTO_MOVIMIENTO, FECHA_EVENTO_MOVIMIENTO),
                (RowCallbackHandler) rs -> estados.put(rs.getString("estado"), rs.getLong("cantidad")),
                cuentaId, ts(desde), ts(hasta));
        long total = estados.values().stream().mapToLong(Long::longValue).sum();
        long completados = estados.getOrDefault("COMPLETADO", 0L);
        BigDecimal monto = suma("""
                SELECT coalesce(sum(CASE tipo
                    WHEN 'DEPOSITO' THEN monto
                    WHEN 'RETIRO' THEN -monto
                    ELSE 0
                END),0) FROM movimiento_fondos WHERE cuenta_id=? AND estado='COMPLETADO'
                  AND %s>=? AND %s<?
                """.formatted(FECHA_EVENTO_MOVIMIENTO, FECHA_EVENTO_MOVIMIENTO), cuentaId, ts(desde), ts(hasta));
        jdbc.query("""
                SELECT (%s AT TIME ZONE 'UTC')::date fecha,
                       count(*) FILTER (WHERE estado='COMPLETADO') completados,
                       coalesce(sum(CASE tipo
                           WHEN 'DEPOSITO' THEN monto
                           WHEN 'RETIRO' THEN -monto
                           ELSE 0
                       END) FILTER (WHERE estado='COMPLETADO'),0) monto
                FROM movimiento_fondos WHERE cuenta_id=? AND %s>=? AND %s<?
                GROUP BY fecha
                """.formatted(FECHA_EVENTO_MOVIMIENTO, FECHA_EVENTO_MOVIMIENTO, FECHA_EVENTO_MOVIMIENTO), rs -> {
            Dia d = dia(dias, rs.getObject("fecha", LocalDate.class));
            d.movimientosCompletados = rs.getLong("completados");
            d.montoMovimientos = rs.getBigDecimal("monto");
        }, cuentaId, ts(desde), ts(hasta));
        List<Map<String, Object>> registros = jdbc.query("""
                SELECT id,%s fecha,tipo,estado,monto,moneda,orden_id
                FROM movimiento_fondos WHERE cuenta_id=? AND %s>=? AND %s<? ORDER BY %s,id
                LIMIT ? OFFSET ?
                """.formatted(FECHA_EVENTO_MOVIMIENTO, FECHA_EVENTO_MOVIMIENTO, FECHA_EVENTO_MOVIMIENTO,
                        FECHA_EVENTO_MOVIMIENTO), (rs, n) -> row("id", rs.getObject("id", UUID.class), "fecha", instant(rs, "fecha"),
                "tipo", rs.getString("tipo"), "estado", rs.getString("estado"),
                "monto", decimal(rs.getBigDecimal("monto")), "moneda", rs.getString("moneda"),
                "ordenId", rs.getObject("orden_id", UUID.class)), cuentaId, ts(desde), ts(hasta), tamano, offset);
        return grupo(total, estados, row("completados", completados, "montoCompletado", decimal(monto)),
                registros, pagina, tamano);
    }

    private Map<String, Object> pnl(UUID cuentaId, Instant desde, Instant hasta, TreeMap<LocalDate, Dia> dias) {
        List<Trade> trades = jdbc.query("""
                SELECT t.id,t.ejecutada_en,t.cantidad_ejecutada cantidad,t.precio_ejecucion precio,t.simulada,
                       o.lado,a.ticker,
                       CASE WHEN t.simulada THEN 0 ELSE coalesce(c.monto_total,0) END comision
                FROM transaccion t JOIN orden o ON o.id=t.orden_id JOIN accion a ON a.id=o.accion_id
                LEFT JOIN comision c ON c.transaccion_id=t.id
                WHERE o.cuenta_id=? AND t.ejecutada_en<? ORDER BY t.ejecutada_en,t.id
                """, (rs, n) -> new Trade(rs.getObject("id", UUID.class), instant(rs, "ejecutada_en"),
                rs.getString("ticker"), rs.getString("lado"), rs.getInt("cantidad"),
                rs.getBigDecimal("precio"), rs.getBoolean("simulada"), rs.getBigDecimal("comision")),
                cuentaId, ts(hasta));
        Map<Key, Inventory> inventories = new LinkedHashMap<>();
        BigDecimal realizedReal = CERO;
        BigDecimal realizedSim = CERO;
        for (Trade t : trades) {
            Key key = new Key(t.ticker, t.simulada);
            Inventory inventory = inventories.computeIfAbsent(key, k -> new Inventory());
            BigDecimal gross = t.precio.multiply(BigDecimal.valueOf(t.cantidad));
            BigDecimal fee = t.comision == null ? BigDecimal.ZERO : t.comision;
            if ("COMPRA".equals(t.lado)) {
                inventory.cantidad += t.cantidad;
                inventory.costo = inventory.costo.add(gross).add(fee);
            } else if (inventory.cantidad >= t.cantidad) {
                BigDecimal costoPromedio = inventory.costo.divide(BigDecimal.valueOf(inventory.cantidad), 8,
                        RoundingMode.HALF_UP);
                BigDecimal costoVendido = costoPromedio.multiply(BigDecimal.valueOf(t.cantidad));
                BigDecimal pnl = gross.subtract(fee).subtract(costoVendido).setScale(DINERO, RoundingMode.HALF_UP);
                inventory.cantidad -= t.cantidad;
                inventory.costo = inventory.cantidad == 0 ? BigDecimal.ZERO : inventory.costo.subtract(costoVendido);
                if (!t.fecha.isBefore(desde)) {
                    Dia d = dia(dias, t.fecha.atOffset(ZoneOffset.UTC).toLocalDate());
                    if (t.simulada) d.pnlSim = d.pnlSim.add(pnl);
                    else d.pnlReal = d.pnlReal.add(pnl);
                    if (t.simulada) realizedSim = realizedSim.add(pnl);
                    else realizedReal = realizedReal.add(pnl);
                }
            }
        }
        return row("real", decimal(realizedReal), "simulada", decimal(realizedSim));
    }

    private long contar(String sql, UUID cuenta, Instant desde, Instant hasta) {
        Long n = jdbc.queryForObject(sql, Long.class, cuenta, ts(desde), ts(hasta));
        return n == null ? 0 : n;
    }

    private BigDecimal suma(String sql, Object... args) {
        BigDecimal valor = jdbc.queryForObject(sql, BigDecimal.class, args);
        return valor == null ? CERO : valor.setScale(DINERO, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> grupo(long total, Map<String, Long> estados, Map<String, Object> agregados,
                                             List<Map<String, Object>> registros, int pagina, int tamano) {
        var salida = new LinkedHashMap<String, Object>();
        salida.put("totalRegistros", total);
        if (!estados.isEmpty()) salida.put("porEstado", estados);
        salida.putAll(agregados);
        salida.put("registros", registros);
        salida.put("pagina", pagina);
        salida.put("tamano", tamano);
        return salida;
    }

    private static Map<String, Object> row(Object... valores) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < valores.length; i += 2) map.put((String) valores[i], valores[i + 1]);
        return map;
    }

    private static String decimal(BigDecimal d) {
        return d == null ? null : d.setScale(DINERO, RoundingMode.HALF_UP).toPlainString();
    }

    private static Timestamp ts(Instant instant) { return Timestamp.from(instant); }
    private static Instant instant(ResultSet rs, String col) throws SQLException { return rs.getTimestamp(col).toInstant(); }
    private static Dia dia(TreeMap<LocalDate, Dia> dias, LocalDate fecha) { return dias.computeIfAbsent(fecha, Dia::new); }

    private record Trade(UUID id, Instant fecha, String ticker, String lado, int cantidad, BigDecimal precio,
                         boolean simulada, BigDecimal comision) { }
    private record Key(String ticker, boolean simulada) { }
    private static final class Inventory { long cantidad; BigDecimal costo = BigDecimal.ZERO; }

    private static final class Dia {
        final LocalDate fecha;
        long ordenes;
        long transacciones;
        BigDecimal volumenReal = BigDecimal.ZERO;
        BigDecimal volumenSimulado = BigDecimal.ZERO;
        BigDecimal comisiones = BigDecimal.ZERO;
        long movimientosCompletados;
        BigDecimal montoMovimientos = BigDecimal.ZERO;
        BigDecimal pnlReal = BigDecimal.ZERO;
        BigDecimal pnlSim = BigDecimal.ZERO;
        Dia(LocalDate fecha) { this.fecha = fecha; }
        Map<String, Object> respuesta() {
            return row("fecha", fecha, "ordenes", ordenes, "transacciones", transacciones,
                    "volumenBrutoReal", decimal(volumenReal), "volumenBrutoSimulado", decimal(volumenSimulado),
                    "comisionesTotal", decimal(comisiones), "movimientosCompletados", movimientosCompletados,
                    "montoMovimientosCompletados", decimal(montoMovimientos),
                    "gananciaPerdidaRealizadaReal", decimal(pnlReal),
                    "gananciaPerdidaRealizadaSimulada", decimal(pnlSim));
        }
    }
}
