package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.seguimiento.application.port.out.SeguimientoRepositoryPort;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaInactivaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaYaActivaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoEliminadoException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoNoEncontradoException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoYaActivoException;
import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;
import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Watchlist y alertas sobre {@code lista_observacion_item} y {@code alerta_precio} (SCRUM-55). */
public class SeguimientoJdbcAdapter implements SeguimientoRepositoryPort {

    private static final String ELEMENTO = """
            SELECT a.ticker, a.nombre_empresa, l.activa, l.agregado_en
            FROM lista_observacion_item l
            JOIN accion a ON a.id = l.accion_id
            WHERE l.inversionista_id = ?
            """;

    /** Solo las condiciones que se pueden evaluar hoy. */
    private static final String ALERTA = """
            SELECT al.id, al.inversionista_id, a.ticker, al.condicion, al.umbral, al.activa, al.creada_en,
                   al.ultima_activacion_en
            FROM alerta_precio al
            JOIN accion a ON a.id = al.accion_id
            WHERE al.condicion IN ('POR_ENCIMA', 'POR_DEBAJO')
            """;

    private static final RowMapper<ElementoWatchlist> MAPA_ELEMENTO = (rs, i) -> new ElementoWatchlist(
            rs.getString("ticker"), rs.getString("nombre_empresa"), rs.getBoolean("activa"),
            instante(rs, "agregado_en"), null);

    private static final RowMapper<AlertaPrecio> MAPA_ALERTA = (rs, i) -> new AlertaPrecio(
            rs.getObject("id", UUID.class), rs.getObject("inversionista_id", UUID.class), rs.getString("ticker"),
            CondicionAlerta.valueOf(rs.getString("condicion")), rs.getBigDecimal("umbral"), rs.getBoolean("activa"),
            instante(rs, "creada_en"), instante(rs, "ultima_activacion_en"), null);

    private final JdbcTemplate jdbc;

    public SeguimientoJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public List<ElementoWatchlist> watchlist(UUID inversionistaId) {
        return jdbc.query(ELEMENTO + " ORDER BY l.agregado_en DESC, a.ticker", MAPA_ELEMENTO, inversionistaId);
    }

    @Override
    public Optional<ElementoWatchlist> elemento(UUID inversionistaId, String ticker) {
        return jdbc.query(ELEMENTO + " AND a.ticker = ?", MAPA_ELEMENTO, inversionistaId, ticker).stream().findFirst();
    }

    /**
     * {@code ON CONFLICT DO NOTHING} en vez de capturar la clave duplicada: así la transacción no
     * queda abortada y se puede leer la fila con la que chocó para responder el código correcto
     * ({@code ELEMENTO_ACTIVO} o {@code ELEMENTO_ELIMINADO}).
     */
    @Override
    public void agregar(UUID inversionistaId, String ticker, Instant ahora) {
        int filas = jdbc.update("""
                INSERT INTO lista_observacion_item (inversionista_id, accion_id, agregado_en)
                SELECT ?, id, ? FROM accion WHERE ticker = ?
                ON CONFLICT DO NOTHING
                """, inversionistaId, Timestamp.from(ahora), ticker);
        if (filas == 0) {
            ElementoWatchlist existente = elemento(inversionistaId, ticker)
                    .orElseThrow(ElementoNoEncontradoException::new);
            throw existente.activa() ? new ElementoYaActivoException() : new ElementoEliminadoException();
        }
    }

    @Override
    public void cambiarElemento(UUID inversionistaId, String ticker, boolean activa) {
        jdbc.update("""
                UPDATE lista_observacion_item l SET activa = ?
                FROM accion a
                WHERE a.id = l.accion_id AND l.inversionista_id = ? AND a.ticker = ?
                """, activa, inversionistaId, ticker);
    }

    @Override
    public List<AlertaPrecio> alertas(UUID inversionistaId) {
        return jdbc.query(ALERTA + " AND al.inversionista_id = ? ORDER BY al.creada_en DESC, al.id", MAPA_ALERTA,
                inversionistaId);
    }

    @Override
    public Optional<AlertaPrecio> alerta(UUID inversionistaId, UUID alertaId) {
        return jdbc.query(ALERTA + " AND al.inversionista_id = ? AND al.id = ?", MAPA_ALERTA, inversionistaId,
                alertaId).stream().findFirst();
    }

    @Override
    public Optional<AlertaPrecio> alertaConRegla(UUID inversionistaId, String ticker, CondicionAlerta condicion,
                                                 BigDecimal umbral) {
        return jdbc.query(ALERTA + " AND al.inversionista_id = ? AND a.ticker = ? AND al.condicion = ? AND al.umbral = ?",
                MAPA_ALERTA, inversionistaId, ticker, condicion.name(), umbral).stream().findFirst();
    }

    /** Igual que {@link #agregar}: si choca con otra alerta igual, responde según su estado. */
    @Override
    public void guardarAlerta(AlertaPrecio alerta) {
        int filas = jdbc.update("""
                INSERT INTO alerta_precio (id, inversionista_id, accion_id, condicion, umbral, activa, creada_en)
                SELECT ?, ?, id, ?, ?, ?, ? FROM accion WHERE ticker = ?
                ON CONFLICT DO NOTHING
                """, alerta.id(), alerta.inversionistaId(), alerta.condicion().name(), alerta.umbral(),
                alerta.activa(), Timestamp.from(alerta.creadaEn()), alerta.ticker());
        if (filas == 0) {
            AlertaPrecio existente = alertaConRegla(alerta.inversionistaId(), alerta.ticker(), alerta.condicion(),
                    alerta.umbral()).orElseThrow(() -> new IllegalStateException(
                            "No se pudo guardar la alerta de " + alerta.ticker()));
            throw existente.activa() ? new AlertaYaActivaException() : new AlertaInactivaException();
        }
    }

    @Override
    public void cambiarAlerta(UUID alertaId, boolean activa) {
        jdbc.update("UPDATE alerta_precio SET activa = ? WHERE id = ?", activa, alertaId);
    }

    @Override
    public List<AlertaPrecio> alertasActivas() {
        return jdbc.query(ALERTA + " AND al.activa ORDER BY a.ticker, al.creada_en", MAPA_ALERTA);
    }

    @Override
    public boolean marcarDisparada(UUID alertaId, Instant cuando) {
        return jdbc.update("""
                UPDATE alerta_precio SET activa = FALSE, ultima_activacion_en = ?
                WHERE id = ? AND activa
                """, Timestamp.from(cuando), alertaId) == 1;
    }

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        Timestamp valor = rs.getTimestamp(columna);
        return valor == null ? null : valor.toInstant();
    }
}
