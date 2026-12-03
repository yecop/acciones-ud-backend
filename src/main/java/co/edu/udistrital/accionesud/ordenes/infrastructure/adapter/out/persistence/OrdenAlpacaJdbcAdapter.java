package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia real sobre V4, V14 y V16. Todas las escrituras ocurren dentro de la transacción
 * corta que abre el caso de uso; nunca durante una llamada HTTP.
 */
public class OrdenAlpacaJdbcAdapter implements OrdenAlpacaRepositoryPort {

    private static final String COLUMNAS = """
            SELECT o.id, o.cuenta_id, o.accion_id, o.creada_por_id, a.ticker, o.lado, o.cantidad,
                   o.tipo_orden_id, o.precio_limite, o.precio_stop, o.trace_id, o.broker_order_id,
                   o.estado_externo
            FROM orden o JOIN accion a ON a.id = o.accion_id
            """;

    private final JdbcTemplate jdbc;
    private final Clock reloj;
    private final LiquidacionOrdenJdbc liquidacion;

    public OrdenAlpacaJdbcAdapter(JdbcTemplate jdbc, Clock reloj) {
        this.liquidacion = new LiquidacionOrdenJdbc(Objects.requireNonNull(jdbc));
        this.jdbc = Objects.requireNonNull(jdbc);
        this.reloj = Objects.requireNonNull(reloj);
    }

    private static final RowMapper<OrdenLocal> MAPA = (rs, i) -> new OrdenLocal(
            (UUID) rs.getObject("id"),
            (UUID) rs.getObject("cuenta_id"),
            rs.getInt("accion_id"),
            (UUID) rs.getObject("creada_por_id"),
            rs.getString("ticker"),
            OrdenBroker.Lado.valueOf(rs.getString("lado")),
            rs.getInt("cantidad"),
            tipoDe(rs.getInt("tipo_orden_id")),
            rs.getBigDecimal("precio_limite"),
            rs.getBigDecimal("precio_stop"),
            rs.getString("trace_id"));

    private static OrdenBroker.Tipo tipoDe(int id) {
        return switch (id) {
            case 2 -> OrdenBroker.Tipo.LIMIT;
            case 3 -> OrdenBroker.Tipo.STOP_LOSS;
            case 4 -> OrdenBroker.Tipo.TAKE_PROFIT;
            default -> OrdenBroker.Tipo.MARKET;
        };
    }

    private static int tipoId(OrdenBroker.Tipo tipo) {
        return switch (tipo) {
            case MARKET -> 1;
            case LIMIT -> 2;
            case STOP_LOSS -> 3;
            case TAKE_PROFIT -> 4;
        };
    }

    @Override
    public void insertar(OrdenLocal orden) {
        Instant ahora = reloj.instant();
        jdbc.update("""
                INSERT INTO orden (id, cuenta_id, accion_id, tipo_orden_id, estado_orden_id, creada_por_id,
                                   lado, cantidad, precio_limite, precio_stop, trace_id, client_order_id)
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?)
                """,
                orden.id(), orden.cuentaId(), orden.accionId(), tipoId(orden.tipo()), orden.creadaPorId(),
                orden.lado().name(), orden.cantidad(), orden.precioLimite(), orden.precioStop(),
                orden.traceId(), orden.clientOrderId());
        historial(orden.clientOrderId(), 1, null, orden.traceId(), ahora,
                orden.precioLimite() == null ? BigDecimal.ZERO : orden.precioLimite());
    }

    @Override
    public Optional<OrdenLocal> buscarPorClientOrderId(String clientOrderId) {
        return jdbc.query(COLUMNAS + " WHERE o.client_order_id = ?", MAPA, clientOrderId).stream().findFirst();
    }

    @Override
    public Optional<String> buscarIdExterno(String clientOrderId) {
        return jdbc.query("SELECT broker_order_id FROM orden WHERE client_order_id = ?",
                (rs, fila) -> rs.getString(1), clientOrderId).stream().findFirst();
    }

    @Override
    public Optional<Instant> primerIntentoEn(String clientOrderId) {
        return jdbc.query("SELECT primer_intento_en FROM orden WHERE client_order_id = ?",
                (rs, fila) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(), clientOrderId)
                .stream().filter(Objects::nonNull).findFirst();
    }

    @Override
    public List<OrdenLocal> pendientesDeSincronizacion() {
        return jdbc.query(COLUMNAS + """
                WHERE o.estado_orden_id NOT IN (5, 6, 7, 9, 10, 11)
                  AND o.client_order_id IS NOT NULL
                  -- V16 le puso client_order_id a todas las órdenes: solo cuentan las que sí pasaron por
                  -- Alpaca (hubo un intento de envío, Alpaca devolvió un id o hay un estado externo).
                  AND (o.intentos_envio > 0 OR o.primer_intento_en IS NOT NULL
                       OR o.broker_order_id IS NOT NULL OR o.estado_externo IS NOT NULL)
                  AND (o.broker_order_id IS NULL OR o.estado_externo IS NULL
                       OR o.estado_externo IN ('unknown', 'new', 'accepted',
                                               'partially_filled', 'pending_cancel'))
                ORDER BY o.creada_en
                """, MAPA);
    }

    @Override
    public int registrarIntento(String clientOrderId, Instant ahora) {
        List<Integer> valores = jdbc.query("""
                UPDATE orden SET intentos_envio = intentos_envio + 1,
                                 ultimo_intento_en = ?,
                                 primer_intento_en = COALESCE(primer_intento_en, ?)
                WHERE client_order_id = ?
                  -- 2 (ENVIADA) sin id de Alpaca: el despachador la reclamó pero Alpaca aún no la conoce.
                  AND (estado_orden_id IN (1, 8) OR (estado_orden_id = 2 AND broker_order_id IS NULL))
                RETURNING intentos_envio
                """, (ResultSetExtractor<List<Integer>>) rs -> {
            List<Integer> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getInt(1));
            }
            return out;
        }, Timestamp.from(ahora), Timestamp.from(ahora), clientOrderId);
        // El UPDATE compite por el bloqueo de la misma fila que cancelar(). Si la cancelación
        // confirmó primero, el estado ya no es PENDIENTE/EN_REVISION y no hay permiso para POST.
        return valores.isEmpty() ? 0 : valores.get(0);
    }

    @Override
    public int intentosEnvio(String clientOrderId) {
        return jdbc.query("SELECT intentos_envio FROM orden WHERE client_order_id = ?",
                (rs, fila) -> rs.getInt(1), clientOrderId).stream().findFirst().orElse(0);
    }

    @Override
    public ResultadoGuardado guardar(DatosSincronizacion datos) {
        Optional<OrdenLocal> orden = buscarPorClientOrderId(datos.clientOrderId());
        if (orden.isEmpty()) {
            throw new IllegalStateException("La orden " + datos.clientOrderId() + " no existe localmente");
        }
        if (datos.idExterno() != null) {
            Integer otra = jdbc.queryForObject(
                    "SELECT count(*) FROM orden WHERE broker_order_id = ? AND client_order_id <> ?",
                    Integer.class, datos.idExterno(), datos.clientOrderId());
            if (otra != null && otra > 0) {
                return new ResultadoGuardado(false, false, true, null, null, null, null);
            }
        }
        EstadoExterno previo = estadoExterno(datos.clientOrderId());
        // [C6-CRÍTICO] Solo se avanza. Un estado terminal nunca se sobrescribe (ni siquiera por
        // otro terminal de la misma fuerza) y un estado repetido no genera historial duplicado.
        boolean actualiza = previo == null
                || (!previo.terminal() && datos.estadoExterno().fuerza() > previo.fuerza());
        Instant ahora = datos.ahora() == null ? reloj.instant() : datos.ahora();
        if (actualiza) {
            int filasActualizadas = jdbc.update("""
                    UPDATE orden SET
                        broker_order_id = COALESCE(?, broker_order_id),
                        estado_orden_id = ?,
                        estado_externo = ?,
                        enviada_a_mercado_en = CASE WHEN ? THEN COALESCE(enviada_a_mercado_en, ?)
                                                    ELSE enviada_a_mercado_en END,
                        sincronizado_externo_en = ?
                    WHERE client_order_id = ? AND estado_orden_id <> 5
                    """,
                    datos.idExterno(), datos.estadoExterno().estadoInterno(), datos.estadoExterno().valor(),
                    datos.estadoExterno().implicaEnvioAMercado(), Timestamp.from(ahora), Timestamp.from(ahora),
                    datos.clientOrderId());
            // La cancelación pudo confirmar mientras el reconciliador consultaba al broker.
            // El UPDATE condicional compite con ella por la misma fila; no se aceptan fills ni
            // historial de una respuesta que perdió esa carrera.
            if (filasActualizadas == 0) {
                return new ResultadoGuardado(false, false, false, previo, null, null, null);
            }
            historial(datos.clientOrderId(), datos.estadoExterno().estadoInterno(), datos.motivoRechazo(),
                    datos.traceId(), ahora, precioReferencia(datos.clientOrderId()));
        } else {
            jdbc.update("UPDATE orden SET sincronizado_externo_en = ? "
                            + "WHERE client_order_id = ? AND estado_orden_id <> 5",
                    Timestamp.from(ahora), datos.clientOrderId());
            return new ResultadoGuardado(false, false, false, previo, null, null, null);
        }

        boolean fillNuevo = false;
        for (FillReal fill : datos.fills()) {
            int insertados = jdbc.update("""
                    INSERT INTO orden_ejecucion (orden_id, id_ejecucion_externa, cantidad_ejecutada,
                                                 precio_ejecucion, ejecutada_en, trace_id)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (id_ejecucion_externa) DO NOTHING
                    """, orden.get().id(), fill.idExterno(), fill.cantidad(), fill.precio(),
                    Timestamp.from(fill.ejecutadaEn() == null ? ahora : fill.ejecutadaEn()), datos.traceId());
            fillNuevo |= insertados > 0;
        }
        BigDecimal cantidad = null;
        BigDecimal precio = null;
        String referencia = null;
        // El agregado se calcula también cuando no hay fills nuevos: la transición a `filled`
        // necesita el último fill ya persistido para publicar el evento determinista.
        Agregado agregado = jdbc.query("""
                SELECT count(*), sum(cantidad_ejecutada), sum(precio_ejecucion * cantidad_ejecutada)
                FROM orden_ejecucion WHERE orden_id = ?
                """, (ResultSetExtractor<Agregado>) rs -> {
            if (!rs.next()) {
                return new Agregado(0, 0, null);
            }
            return new Agregado(rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3));
        }, orden.get().id());
        if (agregado.fills() > 0 && agregado.cantidad() > 0 && agregado.importe() != null) {
            cantidad = BigDecimal.valueOf(agregado.cantidad());
            precio = agregado.importe().divide(cantidad, 4, RoundingMode.HALF_UP);
            referencia = jdbc.query("""
                    SELECT id_ejecucion_externa FROM orden_ejecucion
                    WHERE orden_id = ? ORDER BY ejecutada_en DESC, id DESC LIMIT 1
                    """, (ResultSetExtractor<String>) rs -> rs.next() ? rs.getString(1) : null,
                    orden.get().id());
            if (fillNuevo) {
                registrarTransaccion(orden.get(), datos, cantidad, precio, referencia, ahora);
            }
        }
        // Si Alpaca reporta más ejecutado que los fills guardados (p. ej. no se pudieron leer),
        // se liquida con su cantidad y precio medio para no liberar como sobrante algo ya comprado.
        int ejecutada = cantidad == null ? 0 : cantidad.intValue();
        BigDecimal precioLiquidacion = precio;
        if (datos.cantidadEjecutada() > ejecutada && datos.precioPromedio() != null) {
            ejecutada = datos.cantidadEjecutada();
            precioLiquidacion = datos.precioPromedio();
        }
        liquidacion.liquidar(orden.get().id(), ejecutada, precioLiquidacion, datos.estadoExterno().terminal(),
                datos.traceId(), ahora);
        return new ResultadoGuardado(true, fillNuevo, false, previo, cantidad, precio, referencia);
    }

    private void registrarTransaccion(OrdenLocal orden, DatosSincronizacion datos, BigDecimal cantidad,
                                      BigDecimal precio, String referencia, Instant ahora) {
        UUID transaccionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transaccion (id, orden_id, cantidad_ejecutada, precio_ejecucion, ejecutada_en,
                                         referencia_externa, simulada, trace_id)
                VALUES (?, ?, ?, ?, ?, ?, FALSE, ?)
                ON CONFLICT (orden_id) DO UPDATE SET
                    cantidad_ejecutada = EXCLUDED.cantidad_ejecutada,
                    precio_ejecucion = EXCLUDED.precio_ejecucion,
                    ejecutada_en = EXCLUDED.ejecutada_en,
                    referencia_externa = EXCLUDED.referencia_externa,
                    trace_id = EXCLUDED.trace_id
                """, transaccionId, orden.id(), cantidad.intValue(), precio, Timestamp.from(ahora),
                referencia, datos.traceId());
        // La comisión (con su reparto) la registra LiquidacionOrdenJdbc al liquidar la orden.
    }

    private EstadoExterno estadoExterno(String clientOrderId) {
        String valor = jdbc.query("SELECT estado_externo FROM orden WHERE client_order_id = ?",
                (ResultSetExtractor<String>) rs -> rs.next() ? rs.getString(1) : null, clientOrderId);
        return valor == null ? null : EstadoExterno.desde(valor);
    }

    private BigDecimal precioReferencia(String clientOrderId) {
        BigDecimal precio = jdbc.query("SELECT precio_limite FROM orden WHERE client_order_id = ?",
                (ResultSetExtractor<BigDecimal>) rs -> rs.next() ? rs.getBigDecimal(1) : null, clientOrderId);
        return precio == null ? BigDecimal.ZERO : precio;
    }

    private void historial(String clientOrderId, int estado, String motivo, String traceId, Instant ahora,
                           BigDecimal precioReferencia) {
        jdbc.update("""
                INSERT INTO orden_historial_estado (orden_id, estado_orden_id, motivo, fecha,
                                                    precio_referencia, precio_observado_en, trace_id)
                VALUES ((SELECT id FROM orden WHERE client_order_id = ?), ?, ?, ?, ?, ?, ?)
                """, clientOrderId, estado, recortar(motivo), Timestamp.from(ahora),
                precioReferencia == null ? BigDecimal.ZERO : precioReferencia,
                Timestamp.from(ahora), traceId);
    }

    @Override
    public void marcarRevision(String clientOrderId, String motivo, String traceId) {
        marcar(clientOrderId, 8, "unknown", motivo, traceId);
    }

    @Override
    public void marcarFallo(String clientOrderId, String motivo, String traceId) {
        marcar(clientOrderId, 9, "unknown", motivo, traceId);
    }

    @Override
    public void marcarRechazo(String clientOrderId, String motivo, String traceId) {
        marcar(clientOrderId, 6, "rejected", motivo, traceId);
    }

    private void marcar(String clientOrderId, int estado, String externo, String motivo, String traceId) {
        Instant ahora = reloj.instant();
        int filasActualizadas = jdbc.update("""
                UPDATE orden SET estado_orden_id = ?, estado_externo = ?, sincronizado_externo_en = ?
                WHERE client_order_id = ? AND estado_orden_id <> 5
                """, estado, externo, Timestamp.from(ahora), clientOrderId);
        if (filasActualizadas > 0) {
            historial(clientOrderId, estado, motivo, traceId, ahora, precioReferencia(clientOrderId));
            if (LiquidacionOrdenJdbc.esFinal(estado)) {
                // Rechazada o fallida: se liquida lo que alcanzó a ejecutarse y se libera el resto.
                buscarPorClientOrderId(clientOrderId).ifPresent(o -> {
                    Ejecutado e = ejecutado(o.id());
                    liquidacion.liquidar(o.id(), e.cantidad(), e.precio(), true, traceId, ahora);
                });
            }
        }
    }

    private Ejecutado ejecutado(UUID ordenId) {
        return jdbc.query("""
                SELECT COALESCE(sum(cantidad_ejecutada), 0),
                       sum(precio_ejecucion * cantidad_ejecutada) / NULLIF(sum(cantidad_ejecutada), 0)
                FROM orden_ejecucion WHERE orden_id = ?
                """, (ResultSetExtractor<Ejecutado>) rs -> rs.next()
                ? new Ejecutado(rs.getInt(1), rs.getBigDecimal(2)) : new Ejecutado(0, null), ordenId);
    }

    private record Ejecutado(int cantidad, BigDecimal precio) {
    }

    private static String recortar(String motivo) {
        if (motivo == null) {
            return null;
        }
        return motivo.length() > 300 ? motivo.substring(0, 300) : motivo;
    }

    private record Agregado(int fills, int cantidad, BigDecimal importe) {
    }
}
