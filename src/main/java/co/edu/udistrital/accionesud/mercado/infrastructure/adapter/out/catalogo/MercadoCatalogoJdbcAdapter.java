package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.catalogo;

import co.edu.udistrital.accionesud.mercado.domain.exception.MercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.model.CalendarioFeriados;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.HorarioOperacion;
import co.edu.udistrital.accionesud.mercado.domain.model.Mercado;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercadoListado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ConfiguracionMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.MercadoCatalogoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RestriccionesMercadoRepositoryPort;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Catálogo de mercados leído de la base de datos en cada consulta.
 *
 * <p>V2 define {@code mercado} como fuente de verdad de horarios y zonas; V14/V15 aportan
 * feriados y restricciones. Sin caché: toda escritura a través de
 * {@link ConfiguracionMercadoRepositoryPort} es visible en la siguiente lectura.</p>
 */
@Component
@Profile("!test")
public class MercadoCatalogoJdbcAdapter implements MercadoCatalogoPort, ConfiguracionMercadoRepositoryPort,
        RestriccionesMercadoRepositoryPort {

    private static final String SQL_MERCADOS = """
            SELECT id, codigo, nombre, zona_horaria, hora_apertura, hora_cierre
            FROM mercado ORDER BY id
            """;

    private static final String SQL_MERCADO_POR_CODIGO = """
            SELECT id, codigo, nombre, zona_horaria, hora_apertura, hora_cierre
            FROM mercado WHERE codigo = ? ORDER BY id
            """;

    private final JdbcTemplate jdbc;

    public MercadoCatalogoJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Mercado> listar() {
        List<Mercado> mercados = new ArrayList<>();
        for (DatosMercado datos : consultarMercados(null)) {
            mercados.add(construir(datos));
        }
        return mercados;
    }

    @Override
    public Optional<Mercado> buscarPorCodigo(CodigoMercado codigo) {
        return consultarMercados(codigo).stream().findFirst().map(this::construir);
    }

    @Override
    public List<RestriccionMercadoListado> listarTodas() {
        return jdbc.query("""
                SELECT r.id, m.codigo AS mercado, r.motivo, r.activa
                FROM restriccion_mercado r
                JOIN mercado m ON m.id = r.mercado_id
                ORDER BY m.codigo, r.inicia_en DESC, r.id
                """, (rs, fila) -> new RestriccionMercadoListado(
                rs.getObject("id", UUID.class), rs.getString("mercado"), rs.getString("motivo"),
                rs.getBoolean("activa")));
    }

    private List<DatosMercado> consultarMercados(CodigoMercado codigo) {
        if (codigo == null) {
            return jdbc.query(SQL_MERCADOS, (rs, fila) -> new DatosMercado(
                    rs.getShort("id"),
                    CodigoMercado.desde(rs.getString("codigo")),
                    rs.getString("nombre"),
                    rs.getString("zona_horaria"),
                    rs.getTime("hora_apertura").toLocalTime(),
                    rs.getTime("hora_cierre").toLocalTime()));
        }
        return jdbc.query(SQL_MERCADO_POR_CODIGO, (rs, fila) -> new DatosMercado(
                rs.getShort("id"),
                CodigoMercado.desde(rs.getString("codigo")),
                rs.getString("nombre"),
                rs.getString("zona_horaria"),
                rs.getTime("hora_apertura").toLocalTime(),
                rs.getTime("hora_cierre").toLocalTime()), codigo.name());
    }

    private Mercado construir(DatosMercado datos) {
        CalendarioFeriados.Builder feriados = CalendarioFeriados.builder();
        jdbc.query("SELECT fecha, descripcion FROM feriado_mercado WHERE mercado_id = ? ORDER BY fecha",
                (RowCallbackHandler) rs -> feriados.agregarFeriado(datos.codigo(),
                        rs.getDate("fecha").toLocalDate(), rs.getString("descripcion")),
                datos.id());

        List<RestriccionMercado> restricciones = jdbc.query("""
                        SELECT id, inicia_en, termina_en, motivo
                        FROM restriccion_mercado
                        WHERE mercado_id = ? AND activa = TRUE
                        ORDER BY inicia_en
                        """,
                (rs, fila) -> {
                    Timestamp fin = rs.getTimestamp("termina_en");
                    return new RestriccionMercado(
                            rs.getObject("id", UUID.class),
                            rs.getTimestamp("inicia_en").toInstant(),
                            fin == null ? null : fin.toInstant(),
                            rs.getString("motivo"));
                }, datos.id());

        return Mercado.conDiasHabilesEstandar(datos.codigo(), datos.nombre(),
                ZoneId.of(datos.zonaHoraria()),
                HorarioOperacion.de(datos.apertura(), datos.cierre()),
                feriados.construir(), restricciones);
    }

    @Override
    public void actualizarHorario(CodigoMercado codigo, String zonaHoraria,
                                  LocalTime apertura, LocalTime cierre) {
        int filas = jdbc.update("""
                UPDATE mercado SET zona_horaria = ?, hora_apertura = ?, hora_cierre = ?
                WHERE codigo = ?
                """, zonaHoraria, Time.valueOf(apertura), Time.valueOf(cierre), codigo.name());
        if (filas == 0) {
            throw new MercadoNoEncontradoException(codigo.name());
        }
    }

    @Override
    public void agregarFeriado(CodigoMercado codigo, LocalDate fecha, String descripcion) {
        jdbc.update("""
                INSERT INTO feriado_mercado (id, mercado_id, fecha, descripcion)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (mercado_id, fecha) DO UPDATE SET descripcion = EXCLUDED.descripcion
                """, UUID.randomUUID(), idMercado(codigo), java.sql.Date.valueOf(fecha), descripcion);
    }

    @Override
    public boolean eliminarFeriado(CodigoMercado codigo, LocalDate fecha) {
        return jdbc.update("DELETE FROM feriado_mercado WHERE mercado_id = ? AND fecha = ?",
                idMercado(codigo), java.sql.Date.valueOf(fecha)) == 1;
    }

    @Override
    public UUID agregarRestriccion(CodigoMercado codigo, String motivo,
                                   Instant iniciaEn, Instant terminaEn) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO restriccion_mercado (id, mercado_id, motivo, inicia_en, termina_en, activa)
                VALUES (?, ?, ?, ?, ?, TRUE)
                """, id, idMercado(codigo), motivo, Timestamp.from(iniciaEn),
                terminaEn == null ? null : Timestamp.from(terminaEn));
        return id;
    }

    @Override
    public boolean desactivarRestriccion(CodigoMercado codigo, UUID id) {
        return jdbc.update("""
                UPDATE restriccion_mercado SET activa = FALSE
                WHERE id = ? AND mercado_id = (SELECT id FROM mercado WHERE codigo = ?)
                """, id, codigo.name()) == 1;
    }

    private Short idMercado(CodigoMercado codigo) {
        Short id = jdbc.queryForObject("SELECT id FROM mercado WHERE codigo = ?", Short.class, codigo.name());
        if (id == null) {
            throw new MercadoNoEncontradoException(codigo.name());
        }
        return id;
    }

    private record DatosMercado(short id, CodigoMercado codigo, String nombre, String zonaHoraria,
                                LocalTime apertura, LocalTime cierre) {
    }
}
