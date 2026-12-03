package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionCalculada;
import co.edu.udistrital.accionesud.ordenes.domain.service.CalculadoraComision;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Liquida una orden contra la cuenta: lo ejecutado mueve la posición y el saldo y registra la
 * comisión con su reparto; cuando la orden termina, devuelve lo que sobró de la reserva.
 *
 * <p>Es incremental e idempotente: la orden guarda cuánto ya se liquidó
 * ({@code cantidad_liquidada}, {@code monto_liquidado}), así un fill parcial, un reintento o una
 * consulta repetida del broker nunca cobran ni abonan dos veces. Debe llamarse dentro de la
 * transacción que cambia el estado de la orden.</p>
 */
final class LiquidacionOrdenJdbc {

    static final List<Integer> ESTADOS_FINALES = List.of(5, 6, 7, 9, 10, 11);
    private static final BigDecimal PORCENTAJE_POR_DEFECTO = new BigDecimal("2.00");
    private static final BigDecimal REPARTO_PLATAFORMA_POR_DEFECTO = new BigDecimal("60.00");

    private final JdbcTemplate jdbc;
    private final CalculadoraComision calculadora = new CalculadoraComision();

    LiquidacionOrdenJdbc(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    static boolean esFinal(Integer estadoId) {
        return estadoId != null && ESTADOS_FINALES.contains(estadoId);
    }

    /**
     * @param cantidadEjecutada total ejecutado hasta ahora (acumulado, no el último fill).
     * @param precioPromedio    precio medio de lo ejecutado; puede ser nulo si no hubo ejecución.
     * @param terminada         la orden ya no se ejecutará más: se libera lo que sobró.
     */
    void liquidar(UUID ordenId, int cantidadEjecutada, BigDecimal precioPromedio, boolean terminada,
                  String traceId, Instant ahora) {
        List<Orden> filas = jdbc.query("""
                SELECT o.cuenta_id, o.accion_id, o.lado, o.cantidad, COALESCE(o.monto_reservado, 0),
                       o.cantidad_liquidada, o.monto_liquidado, o.liquidacion_cerrada, o.comisionista_id
                FROM orden o WHERE o.id = ? FOR UPDATE
                """, (rs, i) -> new Orden(rs.getObject(1, UUID.class), rs.getInt(2),
                LadoOrden.valueOf(rs.getString(3)), rs.getInt(4), rs.getBigDecimal(5), rs.getInt(6),
                rs.getBigDecimal(7), rs.getBoolean(8), rs.getObject(9, UUID.class)), ordenId);
        if (filas.isEmpty() || filas.get(0).cerrada()) {
            return;
        }
        Orden o = filas.get(0);
        int ejecutada = Math.min(Math.max(cantidadEjecutada, 0), o.cantidad());
        int nuevas = ejecutada - o.cantidadLiquidada();
        BigDecimal montoLiquidado = o.montoLiquidado();
        String traza = traceId == null ? "liquidacion-" + ordenId : traceId;

        if (nuevas > 0 && precioPromedio != null && precioPromedio.signum() > 0) {
            // Se calcula sobre el acumulado para que el redondeo de varios fills no se desvíe.
            ComisionCalculada calculo = calculadora.calcular(precioPromedio, ejecutada, parametro(
                    "comision.porcentaje", PORCENTAJE_POR_DEFECTO), parametro("comision.reparto.plataforma",
                    REPARTO_PLATAFORMA_POR_DEFECTO), o.comisionistaId() != null, o.lado());
            BigDecimal incremento = calculo.neto().subtract(montoLiquidado).max(BigDecimal.ZERO);
            if (o.lado() == LadoOrden.COMPRA) {
                cobrarCompra(o, incremento);
                sumarPosicion(o, nuevas, precioPromedio);
            } else {
                abonarVenta(o, incremento);
                restarPosicion(o, nuevas);
            }
            movimiento(o.cuentaId(), ordenId, "LIQUIDACION", incremento,
                    "liquidacion-orden-" + ordenId + "-" + ejecutada, traza, ahora);
            registrarComision(ordenId, ejecutada, precioPromedio, calculo, o.comisionistaId(), traza, ahora);
            montoLiquidado = calculo.neto();
            jdbc.update("UPDATE orden SET cantidad_liquidada = ?, monto_liquidado = ? WHERE id = ?",
                    ejecutada, montoLiquidado, ordenId);
        }

        if (terminada) {
            if (o.lado() == LadoOrden.COMPRA) {
                BigDecimal sobrante = o.montoReservado().subtract(montoLiquidado);
                liberarFondos(o.cuentaId(), ordenId, sobrante, traza, ahora);
            } else {
                int sinVender = o.cantidad() - Math.max(ejecutada, o.cantidadLiquidada());
                if (sinVender > 0) {
                    jdbc.update("""
                            UPDATE posicion SET cantidad_reservada = GREATEST(cantidad_reservada - ?, 0)
                            WHERE cuenta_id = ? AND accion_id = ?
                            """, sinVender, o.cuentaId(), o.accionId());
                }
            }
            jdbc.update("UPDATE orden SET liquidacion_cerrada = TRUE WHERE id = ?", ordenId);
        }
    }

    /** Consume la reserva; si el precio real superó lo reservado, la diferencia sale del disponible. */
    private void cobrarCompra(Orden o, BigDecimal monto) {
        if (monto.signum() <= 0) return;
        BigDecimal reservaRestante = o.montoReservado().subtract(o.montoLiquidado()).max(BigDecimal.ZERO);
        BigDecimal desdeReserva = monto.min(reservaRestante);
        BigDecimal desdeDisponible = monto.subtract(desdeReserva);
        // Los GREATEST evitan violar los CHECK >= 0 si el broker ejecutó por encima de lo que había:
        // la operación ya ocurrió en el mercado y no puede deshacerse aquí.
        jdbc.update("""
                UPDATE cuenta_corretaje
                SET saldo_reservado = GREATEST(saldo_reservado - ?, 0),
                    saldo_disponible = GREATEST(saldo_disponible - ?, 0)
                WHERE id = ?
                """, desdeReserva, desdeDisponible, o.cuentaId());
    }

    private void abonarVenta(Orden o, BigDecimal monto) {
        if (monto.signum() <= 0) return;
        jdbc.update("UPDATE cuenta_corretaje SET saldo_disponible = saldo_disponible + ? WHERE id = ?",
                monto, o.cuentaId());
    }

    private void sumarPosicion(Orden o, int cantidad, BigDecimal precio) {
        jdbc.update("""
                INSERT INTO posicion (cuenta_id, accion_id, cantidad, precio_promedio_compra)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (cuenta_id, accion_id) DO UPDATE SET
                    precio_promedio_compra = ROUND((posicion.cantidad * posicion.precio_promedio_compra
                        + EXCLUDED.cantidad * EXCLUDED.precio_promedio_compra)
                        / (posicion.cantidad + EXCLUDED.cantidad), 4),
                    cantidad = posicion.cantidad + EXCLUDED.cantidad
                """, o.cuentaId(), o.accionId(), cantidad, precio.setScale(4, RoundingMode.HALF_UP));
    }

    private void restarPosicion(Orden o, int cantidad) {
        jdbc.update("""
                UPDATE posicion
                SET cantidad = GREATEST(cantidad - ?, 0),
                    cantidad_reservada = LEAST(GREATEST(cantidad_reservada - ?, 0), GREATEST(cantidad - ?, 0))
                WHERE cuenta_id = ? AND accion_id = ?
                """, cantidad, cantidad, cantidad, o.cuentaId(), o.accionId());
        jdbc.update("DELETE FROM posicion WHERE cuenta_id = ? AND accion_id = ? AND cantidad = 0",
                o.cuentaId(), o.accionId());
    }

    private void liberarFondos(UUID cuentaId, UUID ordenId, BigDecimal monto, String traceId, Instant ahora) {
        if (monto == null || monto.signum() <= 0) return;
        int filas = jdbc.update("""
                UPDATE cuenta_corretaje SET saldo_disponible = saldo_disponible + LEAST(?, saldo_reservado),
                                            saldo_reservado = saldo_reservado - LEAST(?, saldo_reservado)
                WHERE id = ?
                """, monto, monto, cuentaId);
        if (filas > 0) {
            movimiento(cuentaId, ordenId, "LIBERACION", monto, "liberacion-orden-" + ordenId, traceId, ahora);
        }
    }

    private void registrarComision(UUID ordenId, int cantidad, BigDecimal precio, ComisionCalculada calculo,
                                   UUID comisionistaId, String traceId, Instant ahora) {
        // La transacción la crea el adaptador del broker; si no existe (broker simulado) se crea aquí.
        jdbc.update("""
                INSERT INTO transaccion (id, orden_id, cantidad_ejecutada, precio_ejecucion, ejecutada_en,
                                         simulada, trace_id)
                VALUES (?, ?, ?, ?, ?, TRUE, ?)
                ON CONFLICT (orden_id) DO NOTHING
                """, UUID.randomUUID(), ordenId, cantidad, precio, Timestamp.from(ahora), traceId);
        UUID transaccionId = jdbc.queryForObject("SELECT id FROM transaccion WHERE orden_id = ?",
                UUID.class, ordenId);
        jdbc.update("""
                INSERT INTO comision (transaccion_id, porcentaje, monto_total, monto_plataforma,
                                      monto_comisionista, comisionista_id, liquidada_en, trace_id, orden_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (transaccion_id) DO UPDATE SET
                    porcentaje = EXCLUDED.porcentaje,
                    monto_total = EXCLUDED.monto_total,
                    monto_plataforma = EXCLUDED.monto_plataforma,
                    monto_comisionista = EXCLUDED.monto_comisionista,
                    comisionista_id = EXCLUDED.comisionista_id,
                    liquidada_en = EXCLUDED.liquidada_en,
                    trace_id = EXCLUDED.trace_id
                """, transaccionId, calculo.porcentaje(), calculo.valor(), calculo.valorPlataforma(),
                calculo.valorComisionista(), comisionistaId, Timestamp.from(ahora), traceId, ordenId);
    }

    private void movimiento(UUID cuentaId, UUID ordenId, String tipo, BigDecimal monto, String clave,
                            String traceId, Instant ahora) {
        if (monto == null || monto.signum() <= 0) return;
        jdbc.update("""
                INSERT INTO movimiento_fondos (id, cuenta_id, tipo, estado, monto, moneda, clave_idempotencia,
                                               orden_id, trace_id, creado_en, completado_en)
                VALUES (?, ?, ?, 'COMPLETADO', ?, 'USD', ?, ?, ?, ?, ?)
                ON CONFLICT (clave_idempotencia) DO NOTHING
                """, UUID.randomUUID(), cuentaId, tipo, monto.setScale(2, RoundingMode.HALF_UP), clave, ordenId,
                traceId, Timestamp.from(ahora), Timestamp.from(ahora));
    }

    private BigDecimal parametro(String clave, BigDecimal defecto) {
        List<String> valores = jdbc.queryForList("SELECT valor FROM parametro_sistema WHERE clave = ?",
                String.class, clave);
        if (valores.isEmpty() || valores.get(0) == null) return defecto;
        try {
            return new BigDecimal(valores.get(0).trim());
        } catch (NumberFormatException e) {
            return defecto;
        }
    }

    private record Orden(UUID cuentaId, int accionId, LadoOrden lado, int cantidad, BigDecimal montoReservado,
                         int cantidadLiquidada, BigDecimal montoLiquidado, boolean cerrada,
                         UUID comisionistaId) { }
}
