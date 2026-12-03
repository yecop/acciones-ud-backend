package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.domain.exception.ConflictoIdempotenciaException;
import co.edu.udistrital.accionesud.cuenta.domain.exception.FondosInsuficientesException;
import co.edu.udistrital.accionesud.cuenta.domain.exception.CuentaNoEncontradaException;
import co.edu.udistrital.accionesud.mercado.domain.exception.AccionNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesRepositorioPort;
import co.edu.udistrital.accionesud.ordenes.application.dto.HistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.TransaccionOrden;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.TransicionOrdenNoPermitidaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCondicionalPendiente;
import co.edu.udistrital.accionesud.ordenes.domain.exception.AccionesInsuficientesException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import java.util.List;
import java.util.ArrayList;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persiste orden, reserva y primer estado dentro de la transacción de aplicación. */
public class OrdenesJdbcAdapter implements OrdenesRepositorioPort {
    private final JdbcTemplate jdbc;

    public OrdenesJdbcAdapter(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    @Override
    public java.util.List<OrdenCondicionalPendiente> buscarPendientesCondicionales() {
        return jdbc.query("""
                SELECT o.id, a.ticker, o.lado, t.nombre AS tipo, o.precio_stop
                FROM orden o
                JOIN accion a ON a.id = o.accion_id
                JOIN tipo_orden t ON t.id = o.tipo_orden_id
                WHERE o.estado_orden_id = 1 AND o.tipo_orden_id IN (3, 4) AND o.precio_stop IS NOT NULL
                ORDER BY o.creada_en, o.id
                """, (rs, fila) -> new OrdenCondicionalPendiente(
                rs.getObject("id", UUID.class), rs.getString("ticker"),
                LadoOrden.valueOf(rs.getString("lado")), TipoOrden.valueOf(rs.getString("tipo")),
                rs.getBigDecimal("precio_stop")));
    }

    @Override
    public boolean activarSiPendiente(UUID ordenId, BigDecimal precioObservado, Instant observadoEn,
                                      String traceId, String motivo) {
        int filas = jdbc.update("""
                UPDATE orden SET estado_orden_id = 12, precio_referencia = ?,
                                 despacho_pendiente = TRUE, programada_para = NULL
                WHERE id = ? AND estado_orden_id = 1 AND tipo_orden_id IN (3, 4)
                """, precioObservado, ordenId);
        if (filas == 0) return false;
        jdbc.update("""
                INSERT INTO orden_historial_estado(orden_id, estado_orden_id, cambiado_por_id, motivo,
                    fecha, precio_referencia, precio_observado_en, trace_id)
                VALUES (?, 12, NULL, ?, ?, ?, ?, ?)
                """, ordenId, motivo, Timestamp.from(observadoEn), precioObservado,
                Timestamp.from(observadoEn), traceId);
        return true;
    }

    @Override
    public Optional<OrdenCreada> buscarPorClave(UUID inversionistaId, String claveIdempotencia, String hashSolicitud) {
        UUID cuentaId = jdbc.query("SELECT id FROM cuenta_corretaje WHERE inversionista_id=? FOR UPDATE",
                (rs, i) -> rs.getObject(1, UUID.class), inversionistaId).stream().findFirst()
                .orElseThrow(CuentaNoEncontradaException::new);
        return jdbc.query("""
                SELECT o.id, o.hash_solicitud, o.creada_en, e.nombre AS estado,
                       o.programada_para, m.zona_horaria
                FROM orden o JOIN estado_orden e ON e.id=o.estado_orden_id
                JOIN accion a ON a.id=o.accion_id JOIN mercado m ON m.id=a.mercado_id
                WHERE o.cuenta_id=? AND o.clave_idempotencia=?
                """, (rs, i) -> new Object[] { rs.getObject("id", UUID.class), rs.getString("hash_solicitud"),
                        rs.getTimestamp("creada_en").toInstant(), rs.getString("estado"),
                        rs.getTimestamp("programada_para") == null ? null
                                : rs.getTimestamp("programada_para").toInstant(), rs.getString("zona_horaria") },
                cuentaId, claveIdempotencia).stream()
                .map(row -> {
                    if (!Objects.equals(row[1], hashSolicitud)) throw new ConflictoIdempotenciaException();
                    return new OrdenCreada((UUID) row[0], (String) row[3], (Instant) row[2], true,
                            (Instant) row[4], (String) row[5]);
                }).findFirst();
    }

    @Override
    public OrdenCreada crear(UUID inversionistaId, UUID actorId, String ticker, LadoOrden lado,
                             TipoOrden tipo, int cantidad, BigDecimal precioLimite,
                             BigDecimal precioStop, BigDecimal precioReferencia, BigDecimal montoReservado,
                             Instant precioObservadoEn, String claveIdempotencia, String hashSolicitud,
                             String traceId, UUID comisionistaId, boolean encolada, Instant programadaPara) {
        UUID cuentaId = jdbc.query("SELECT id FROM cuenta_corretaje WHERE inversionista_id=? FOR UPDATE",
                (rs, i) -> rs.getObject(1, UUID.class), inversionistaId).stream().findFirst()
                .orElseThrow(CuentaNoEncontradaException::new);

        var existente = jdbc.query("""
                SELECT o.id, o.hash_solicitud, o.creada_en, e.nombre AS estado,
                       o.programada_para, m.zona_horaria
                FROM orden o JOIN estado_orden e ON e.id=o.estado_orden_id
                JOIN accion a ON a.id=o.accion_id JOIN mercado m ON m.id=a.mercado_id
                WHERE o.cuenta_id=? AND o.clave_idempotencia=?
                """, (rs, i) -> new Object[] { rs.getObject("id", UUID.class), rs.getString("hash_solicitud"),
                        rs.getTimestamp("creada_en").toInstant(), rs.getString("estado"),
                        rs.getTimestamp("programada_para") == null ? null
                                : rs.getTimestamp("programada_para").toInstant(), rs.getString("zona_horaria") },
                cuentaId, claveIdempotencia)
                .stream().findFirst();
        if (existente.isPresent()) {
            String hashExistente = (String) existente.get()[1];
            if (!Objects.equals(hashExistente, hashSolicitud)) throw new ConflictoIdempotenciaException();
            return new OrdenCreada((UUID) existente.get()[0], (String) existente.get()[3],
                    (Instant) existente.get()[2], true, (Instant) existente.get()[4],
                    (String) existente.get()[5]);
        }

        AccionRef accion = jdbc.query("""
                SELECT a.id, m.zona_horaria FROM accion a JOIN mercado m ON m.id=a.mercado_id
                WHERE upper(a.ticker)=upper(?)
                """, (rs, i) -> new AccionRef(rs.getInt("id"), rs.getString("zona_horaria")), ticker)
                .stream().findFirst()
                .orElseThrow(() -> new AccionNoEncontradaException(ticker));
        Integer accionId = accion.id();
        Instant ahora = Instant.now();
        UUID ordenId = UUID.randomUUID();
        BigDecimal referencia = precioReferencia;
        try {
            jdbc.update("""
                    INSERT INTO orden(id, cuenta_id, accion_id, tipo_orden_id, estado_orden_id, creada_por_id,
                        lado, cantidad, precio_limite, precio_stop, clave_idempotencia, trace_id, creada_en,
                        precio_referencia, monto_reservado, hash_solicitud, comisionista_id, encolada, programada_para,
                        despacho_pendiente)
                    VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, ordenId, cuentaId, accionId, tipo.id(), actorId, lado.name(), cantidad,
                    precioLimite, precioStop, claveIdempotencia, traceId, Timestamp.from(ahora),
                    referencia, montoReservado, hashSolicitud, comisionistaId, encolada,
                    programadaPara == null ? null : Timestamp.from(programadaPara),
                    // MARKET/LIMIT van al broker; STOP_LOSS/TAKE_PROFIT esperan a que el evaluador
                    // local cumpla la condición y las active.
                    tipo == TipoOrden.MARKET || tipo == TipoOrden.LIMIT);

            if (lado == LadoOrden.COMPRA) reservarFondos(cuentaId, ordenId, montoReservado, traceId, ahora);
            else reservarAcciones(cuentaId, accionId, cantidad);

            jdbc.update("""
                    INSERT INTO orden_historial_estado(orden_id, estado_orden_id, cambiado_por_id, motivo,
                        fecha, precio_referencia, precio_observado_en, trace_id)
                    VALUES (?, 1, ?, 'Orden creada', ?, ?, ?, ?)
                    """, ordenId, actorId, Timestamp.from(ahora), referencia,
                    Timestamp.from(precioObservadoEn == null ? ahora : precioObservadoEn), traceId);
        } catch (DuplicateKeyException e) {
            throw new ConflictoIdempotenciaException();
        }
        return new OrdenCreada(ordenId, "PENDIENTE", ahora, false,
                encolada ? programadaPara : null, accion.zonaHoraria());
    }

    private void reservarFondos(UUID cuentaId, UUID ordenId, BigDecimal monto, String traceId, Instant ahora) {
        int filas = jdbc.update("""
                UPDATE cuenta_corretaje SET saldo_disponible=saldo_disponible-?, saldo_reservado=saldo_reservado+?
                WHERE id=? AND saldo_disponible>=?
                """, monto, monto, cuentaId, monto);
        if (filas != 1) throw new FondosInsuficientesException();
        jdbc.update("""
                INSERT INTO movimiento_fondos(id, cuenta_id, tipo, estado, monto, moneda, clave_idempotencia,
                    orden_id, trace_id, creado_en, completado_en)
                VALUES (?, ?, 'RESERVA', 'COMPLETADO', ?, 'USD', ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), cuentaId, monto, "reserva-orden-" + ordenId, ordenId,
                traceId, Timestamp.from(ahora), Timestamp.from(ahora));
    }

    private void reservarAcciones(UUID cuentaId, int accionId, int cantidad) {
        int filas = jdbc.update("""
                UPDATE posicion SET cantidad_reservada=cantidad_reservada+?
                WHERE cuenta_id=? AND accion_id=? AND cantidad-cantidad_reservada>=?
                """, cantidad, cuentaId, accionId, cantidad);
        if (filas != 1) throw new AccionesInsuficientesException();
    }

    private record AccionRef(int id, String zonaHoraria) { }

    private static final String SELECT_ORDEN = """
            SELECT o.id, a.ticker, o.lado, t.nombre AS tipo, e.nombre AS estado, o.cantidad,
                   o.precio_limite, o.precio_stop, o.precio_referencia, o.monto_reservado,
                   o.encolada, o.creada_en, o.enviada_a_mercado_en, o.trace_id
            FROM orden o JOIN cuenta_corretaje c ON c.id=o.cuenta_id
            JOIN accion a ON a.id=o.accion_id JOIN tipo_orden t ON t.id=o.tipo_orden_id
            JOIN estado_orden e ON e.id=o.estado_orden_id
            """;
    private static final org.springframework.jdbc.core.RowMapper<OrdenResumen> MAPA_ORDEN = (rs, i) ->
            new OrdenResumen(rs.getObject("id", UUID.class), rs.getString("ticker"), rs.getString("lado"),
                    rs.getString("tipo"), rs.getString("estado"), rs.getInt("cantidad"),
                    rs.getBigDecimal("precio_limite"), rs.getBigDecimal("precio_stop"),
                    rs.getBigDecimal("precio_referencia"), rs.getBigDecimal("monto_reservado"),
                    rs.getBoolean("encolada"), rs.getTimestamp("creada_en").toInstant(),
                    rs.getTimestamp("enviada_a_mercado_en") == null ? null : rs.getTimestamp("enviada_a_mercado_en").toInstant(),
                    rs.getString("trace_id"));

    @Override
    public PaginaOrdenes<OrdenResumen> listar(UUID inversionistaId, String estado, String ticker,
                                               Instant desde, Instant hasta, int pagina, int tamano) {
        StringBuilder where = new StringBuilder(" WHERE c.inversionista_id=?");
        List<Object> args = new ArrayList<>(); args.add(inversionistaId);
        if (estado != null) { where.append(" AND e.nombre=?"); args.add(estado); }
        if (ticker != null) { where.append(" AND upper(a.ticker)=upper(?)"); args.add(ticker); }
        if (desde != null) { where.append(" AND o.creada_en>=?"); args.add(Timestamp.from(desde)); }
        if (hasta != null) { where.append(" AND o.creada_en<=?"); args.add(Timestamp.from(hasta)); }
        long total = jdbc.queryForObject("SELECT count(*) FROM orden o JOIN cuenta_corretaje c ON c.id=o.cuenta_id "
                + "JOIN accion a ON a.id=o.accion_id JOIN estado_orden e ON e.id=o.estado_orden_id" + where,
                Long.class, args.toArray());
        args.add(tamano); args.add(pagina * tamano);
        List<OrdenResumen> filas = jdbc.query(SELECT_ORDEN + where
                + " ORDER BY o.creada_en DESC, o.id DESC LIMIT ? OFFSET ?", MAPA_ORDEN, args.toArray());
        return pagina(filas, pagina, tamano, total);
    }

    @Override
    public Optional<OrdenResumen> buscar(UUID inversionistaId, UUID ordenId) {
        return jdbc.query(SELECT_ORDEN + " WHERE c.inversionista_id=? AND o.id=?", MAPA_ORDEN,
                inversionistaId, ordenId).stream().findFirst();
    }

    @Override
    public PaginaOrdenes<HistorialOrden> historial(UUID inversionistaId, UUID ordenId, int pagina, int tamano) {
        asegurarOrden(inversionistaId, ordenId);
        Long total = jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?", Long.class, ordenId);
        List<HistorialOrden> filas = jdbc.query("""
                SELECT e.nombre, h.cambiado_por_id, h.motivo, h.fecha, h.precio_referencia, h.trace_id
                FROM orden_historial_estado h JOIN estado_orden e ON e.id=h.estado_orden_id
                WHERE h.orden_id=? ORDER BY h.fecha DESC, h.id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> new HistorialOrden(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getTimestamp(4).toInstant(), rs.getBigDecimal(5), rs.getString(6)), ordenId, tamano, pagina * tamano);
        return pagina(filas, pagina, tamano, total);
    }

    @Override
    public PaginaOrdenes<TransaccionOrden> transacciones(UUID inversionistaId, UUID ordenId, int pagina, int tamano) {
        asegurarOrden(inversionistaId, ordenId);
        Long total = jdbc.queryForObject("SELECT count(*) FROM transaccion WHERE orden_id=?", Long.class, ordenId);
        List<TransaccionOrden> filas = jdbc.query("""
                SELECT id, cantidad_ejecutada, precio_ejecucion, ejecutada_en, referencia_externa, simulada, trace_id
                FROM transaccion WHERE orden_id=? ORDER BY ejecutada_en DESC, id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> new TransaccionOrden(rs.getObject(1, UUID.class), rs.getInt(2), rs.getBigDecimal(3),
                rs.getTimestamp(4).toInstant(), rs.getString(5), rs.getBoolean(6), rs.getString(7)),
                ordenId, tamano, pagina * tamano);
        return pagina(filas, pagina, tamano, total);
    }

    private void asegurarOrden(UUID inversionistaId, UUID ordenId) {
        if (jdbc.query("SELECT 1 FROM orden o JOIN cuenta_corretaje c ON c.id=o.cuenta_id WHERE c.inversionista_id=? AND o.id=?",
                (rs, i) -> rs.getInt(1), inversionistaId, ordenId).isEmpty()) throw new OrdenNoEncontradaException();
    }

    private static <T> PaginaOrdenes<T> pagina(List<T> filas, int pagina, int tamano, long total) {
        return new PaginaOrdenes<>(filas, pagina, tamano, total, total == 0 ? 0 : (int) ((total + tamano - 1) / tamano));
    }

    @Override
    public void cancelar(UUID inversionistaId, UUID ordenId, UUID actorId, String traceId) {
        Object[] datos = jdbc.query("""
                SELECT o.cuenta_id, o.accion_id, o.lado, o.estado_orden_id, e.nombre, o.cantidad,
                       o.monto_reservado, o.precio_referencia, o.broker_order_id, o.enviada_a_mercado_en,
                       o.intentos_envio, o.primer_intento_en, o.ultimo_intento_en, o.estado_externo
                FROM orden o JOIN cuenta_corretaje c ON c.id=o.cuenta_id JOIN estado_orden e ON e.id=o.estado_orden_id
                WHERE c.inversionista_id=? AND o.id=? FOR UPDATE OF o, c
                """, (rs, i) -> new Object[]{rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3),
                rs.getInt(4), rs.getString(5), rs.getInt(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                rs.getString(9), rs.getTimestamp(10), rs.getInt(11), rs.getTimestamp(12),
                rs.getTimestamp(13), rs.getString(14)}, inversionistaId, ordenId)
                .stream().findFirst().orElseThrow(OrdenNoEncontradaException::new);
        String estado = (String) datos[4];
        boolean envioIniciado = (int) datos[10] > 0 || datos[11] != null || datos[12] != null
                || datos[8] != null || datos[9] != null || datos[13] != null;
        if ((int) datos[3] != 1 || envioIniciado)
            throw new TransicionOrdenNoPermitidaException(estado);
        UUID cuentaId = (UUID) datos[0]; int accionId = (int) datos[1];
        String lado = (String) datos[2]; int cantidad = (int) datos[5];
        BigDecimal monto = (BigDecimal) datos[6]; Instant ahora = Instant.now();
        if ("COMPRA".equals(lado) && monto != null && monto.signum() > 0) {
            int filas = jdbc.update("""
                    UPDATE cuenta_corretaje SET saldo_disponible=saldo_disponible+?, saldo_reservado=saldo_reservado-?
                    WHERE id=? AND saldo_reservado>=?
                    """, monto, monto, cuentaId, monto);
            if (filas != 1) throw new IllegalStateException("No se pudo liberar la reserva de fondos");
            jdbc.update("""
                    INSERT INTO movimiento_fondos(id, cuenta_id, tipo, estado, monto, moneda, clave_idempotencia,
                        orden_id, trace_id, creado_en, completado_en)
                    VALUES (?, ?, 'LIBERACION', 'COMPLETADO', ?, 'USD', ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), cuentaId, monto, "liberacion-orden-" + ordenId, ordenId,
                    traceId, Timestamp.from(ahora), Timestamp.from(ahora));
        } else if ("VENTA".equals(lado)) {
            int filas = jdbc.update("UPDATE posicion SET cantidad_reservada=cantidad_reservada-? "
                    + "WHERE cuenta_id=? AND accion_id=? AND cantidad_reservada>=?", cantidad, cuentaId, accionId, cantidad);
            if (filas != 1) throw new IllegalStateException("No se pudo liberar la reserva de acciones");
        }
        jdbc.update("UPDATE orden SET estado_orden_id=5 WHERE id=?", ordenId);
        jdbc.update("""
                INSERT INTO orden_historial_estado(orden_id, estado_orden_id, cambiado_por_id, motivo, fecha,
                    precio_referencia, precio_observado_en, trace_id)
                VALUES (?, 5, ?, 'Cancelada por el usuario', ?, ?, ?, ?)
                """, ordenId, actorId, Timestamp.from(ahora),
                datos[7] == null ? BigDecimal.ZERO : datos[7], Timestamp.from(ahora), traceId);
    }

}
