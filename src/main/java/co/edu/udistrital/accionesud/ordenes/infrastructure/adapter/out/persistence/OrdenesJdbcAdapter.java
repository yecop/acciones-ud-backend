package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.domain.exception.ConflictoIdempotenciaException;
import co.edu.udistrital.accionesud.cuenta.domain.exception.FondosInsuficientesException;
import co.edu.udistrital.accionesud.cuenta.domain.exception.CuentaNoEncontradaException;
import co.edu.udistrital.accionesud.mercado.domain.exception.AccionNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCondicionalPendiente;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesPort;
import co.edu.udistrital.accionesud.ordenes.domain.exception.AccionesInsuficientesException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persiste orden, reserva y primer estado dentro de la transacción de aplicación. */
public class OrdenesJdbcAdapter implements OrdenesPort {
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
                UPDATE orden SET estado_orden_id = 12, precio_referencia = ?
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
                SELECT o.id, o.hash_solicitud, o.creada_en, e.nombre AS estado
                FROM orden o JOIN estado_orden e ON e.id=o.estado_orden_id
                WHERE o.cuenta_id=? AND o.clave_idempotencia=?
                """, (rs, i) -> new Object[] { rs.getObject("id", UUID.class), rs.getString("hash_solicitud"),
                        rs.getTimestamp("creada_en").toInstant(), rs.getString("estado") }, cuentaId, claveIdempotencia).stream()
                .map(row -> {
                    if (!Objects.equals(row[1], hashSolicitud)) throw new ConflictoIdempotenciaException();
                    return new OrdenCreada((UUID) row[0], (String) row[3], (Instant) row[2], true);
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
                SELECT o.id, o.hash_solicitud, o.creada_en, e.nombre AS estado
                FROM orden o JOIN estado_orden e ON e.id=o.estado_orden_id
                WHERE o.cuenta_id=? AND o.clave_idempotencia=?
                """, (rs, i) -> new Object[] { rs.getObject("id", UUID.class), rs.getString("hash_solicitud"),
                        rs.getTimestamp("creada_en").toInstant(), rs.getString("estado") }, cuentaId, claveIdempotencia)
                .stream().findFirst();
        if (existente.isPresent()) {
            String hashExistente = (String) existente.get()[1];
            if (!Objects.equals(hashExistente, hashSolicitud)) throw new ConflictoIdempotenciaException();
            return new OrdenCreada((UUID) existente.get()[0], (String) existente.get()[3],
                    (Instant) existente.get()[2], true);
        }

        Integer accionId = jdbc.query("SELECT id FROM accion WHERE upper(ticker)=upper(?)",
                (rs, i) -> rs.getInt(1), ticker).stream().findFirst()
                .orElseThrow(() -> new AccionNoEncontradaException(ticker));
        Instant ahora = Instant.now();
        UUID ordenId = UUID.randomUUID();
        BigDecimal referencia = precioReferencia;
        try {
            jdbc.update("""
                    INSERT INTO orden(id, cuenta_id, accion_id, tipo_orden_id, estado_orden_id, creada_por_id,
                        lado, cantidad, precio_limite, precio_stop, clave_idempotencia, trace_id, creada_en,
                        precio_referencia, monto_reservado, hash_solicitud, comisionista_id, encolada, programada_para)
                    VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, ordenId, cuentaId, accionId, tipo.id(), actorId, lado.name(), cantidad,
                    precioLimite, precioStop, claveIdempotencia, traceId, Timestamp.from(ahora),
                    referencia, montoReservado, hashSolicitud, comisionistaId, encolada,
                    programadaPara == null ? null : Timestamp.from(programadaPara));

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
        return new OrdenCreada(ordenId, "PENDIENTE", ahora, false);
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

}
