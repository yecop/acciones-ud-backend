package co.edu.udistrital.accionesud.db;

import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.ordenes.domain.model.TransaccionSimulada;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.EjecucionInternacionalJdbcAdapter;
import co.edu.udistrital.accionesud.support.PostgresIntegrationSupport;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SCRUM-44: índices V17, `simulada=TRUE` y barreras de unicidad en PostgreSQL real. */
@Testcontainers(disabledWithoutDocker = true)
class EjecucionInternacionalPostgresIntegrationTest extends PostgresIntegrationSupport {

    private static final Instant INSTANTE = Instant.parse("2026-11-29T10:15:30Z");
    private static final String TRAZA = "0f1e2d3c-4b5a-4968-8776-655443322110";

    // El contenedor PostgreSQL se comparte con las demás suites: cada prueba elimina solo sus
    // propias filas para no alterar los recuentos globales de MigracionesIntegrationTest.
    private static final List<UUID> ORDENES_CREADAS = new CopyOnWriteArrayList<>();
    private static final List<UUID> CUENTAS_CREADAS = new CopyOnWriteArrayList<>();
    private static final List<UUID> USUARIOS_CREADOS = new CopyOnWriteArrayList<>();

    private static JdbcTemplate jdbc;
    private static EjecucionInternacionalJdbcAdapter repositorio;

    @BeforeAll
    static void migrar() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                contendor().getJdbcUrl(), contendor().getUsername(), contendor().getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        repositorio = new EjecucionInternacionalJdbcAdapter(jdbc);
    }

    @AfterEach
    void limpiarDatosPropios() {
        for (UUID ordenId : ORDENES_CREADAS) {
            jdbc.update("DELETE FROM transaccion WHERE orden_id = ?", ordenId);
            jdbc.update("DELETE FROM orden_ejecucion WHERE orden_id = ?", ordenId);
            jdbc.update("DELETE FROM orden WHERE id = ?", ordenId);
        }
        for (UUID cuentaId : CUENTAS_CREADAS) {
            jdbc.update("DELETE FROM cuenta_corretaje WHERE id = ?", cuentaId);
        }
        for (UUID usuarioId : USUARIOS_CREADOS) {
            jdbc.update("DELETE FROM inversionista WHERE usuario_id = ?", usuarioId);
            jdbc.update("DELETE FROM usuario WHERE id = ?", usuarioId);
        }
        ORDENES_CREADAS.clear();
        CUENTAS_CREADAS.clear();
        USUARIOS_CREADOS.clear();
    }

    @Test
    void migracionV17CreaIndicesSinCambiarContrato() {
        List<String> indices = jdbc.queryForList("""
                SELECT indexname FROM pg_indexes
                WHERE tablename IN ('orden_ejecucion', 'transaccion')
                """, String.class);
        assertThat(indices).contains("idx_ejecucion_internacional_orden", "idx_transaccion_simulada_orden");

        UUID ordenId = crearOrden();
        String idExterno = "int-sim-LSE-" + ordenId + "-1";
        insertarEjecucion(ordenId, idExterno);
        assertThatThrownBy(() -> insertarEjecucion(ordenId, idExterno))
                .isInstanceOf(DataAccessException.class);

        UUID otraOrden = crearOrden(); // registrada para la limpieza posterior
        jdbc.update("""
                INSERT INTO transaccion (id, orden_id, cantidad_ejecutada, precio_ejecucion,
                                         ejecutada_en, trace_id)
                VALUES (?, ?, 1, 10.0000, ?, ?)
                """, UUID.randomUUID(), otraOrden, java.sql.Timestamp.from(INSTANTE), TRAZA);
        Boolean simulada = jdbc.queryForObject(
                "SELECT simulada FROM transaccion WHERE orden_id = ?", Boolean.class, otraOrden);
        assertThat(simulada).isFalse();
    }

    @Test
    void transaccionQuedaMarcadaComoSimuladaEnBase() {
        UUID ordenId = crearOrden();
        EjecucionSimulada ejecucion = ejecucion(ordenId);

        assertThat(repositorio.guardarEjecucion(ejecucion)).isTrue();
        repositorio.guardarTransaccion(transaccion(ordenId, ejecucion, TRAZA));

        Boolean simulada = jdbc.queryForObject(
                "SELECT simulada FROM transaccion WHERE orden_id = ?", Boolean.class, ordenId);
        String referencia = jdbc.queryForObject(
                "SELECT referencia_externa FROM transaccion WHERE orden_id = ?", String.class, ordenId);
        assertThat(simulada).isTrue();
        assertThat(referencia).isEqualTo(ejecucion.idEjecucionExterna());
        assertThat(repositorio.numeroEjecuciones(ordenId)).isEqualTo(1);
        assertThat(repositorio.buscarTransaccion(ordenId)).isPresent();
    }

    @Test
    void transaccionRealPrevioNoSeDevuelveComoSimulada() {
        UUID ordenId = crearOrden();
        jdbc.update("""
                INSERT INTO transaccion (id, orden_id, cantidad_ejecutada, precio_ejecucion,
                                         ejecutada_en, trace_id)
                VALUES (?, ?, 1, 10.0000, ?, ?)
                """, UUID.randomUUID(), ordenId, java.sql.Timestamp.from(INSTANTE), TRAZA);

        assertThat(repositorio.existeTransaccion(ordenId)).isTrue();
        assertThat(repositorio.buscarTransaccion(ordenId)).isEmpty();
    }

    @Test
    void reintentoConservaElTraceIdPersistido() {
        UUID ordenId = crearOrden();
        EjecucionSimulada ejecucion = ejecucion(ordenId);
        assertThat(repositorio.guardarEjecucion(ejecucion)).isTrue();
        repositorio.guardarTransaccion(transaccion(ordenId, ejecucion, TRAZA));

        repositorio.guardarTransaccion(transaccion(ordenId, ejecucion, "trace-de-la-repeticion"));

        String guardado = jdbc.queryForObject(
                "SELECT trace_id FROM transaccion WHERE orden_id = ?", String.class, ordenId);
        Integer filas = jdbc.queryForObject(
                "SELECT count(*) FROM transaccion WHERE orden_id = ?", Integer.class, ordenId);
        assertThat(guardado).isEqualTo(TRAZA);
        assertThat(filas).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT simulada FROM transaccion WHERE orden_id = ?",
                Boolean.class, ordenId)).isTrue();
    }

    @Test
    void fillRepetidoNoSumaDosVeces() {
        UUID ordenId = crearOrden();
        EjecucionSimulada ejecucion = ejecucion(ordenId);

        assertThat(repositorio.guardarEjecucion(ejecucion)).isTrue();
        assertThat(repositorio.guardarEjecucion(ejecucion)).isFalse();
        assertThat(repositorio.numeroEjecuciones(ordenId)).isEqualTo(1);
    }

    private static EjecucionSimulada ejecucion(UUID ordenId) {
        return new EjecucionSimulada(ordenId, "int-sim-LSE-" + ordenId + "-1", "LSE", 2,
                new BigDecimal("175.5000"), INSTANTE, TRAZA, false);
    }

    private static TransaccionSimulada transaccion(UUID ordenId, EjecucionSimulada ejecucion, String trace) {
        return new TransaccionSimulada(UUID.randomUUID(), ordenId, ejecucion.cantidad(), ejecucion.precio(),
                ejecucion.ejecutadaEn(), ejecucion.idEjecucionExterna(), trace, true);
    }

    private static void insertarEjecucion(UUID ordenId, String idExterno) {
        jdbc.update("""
                INSERT INTO orden_ejecucion (orden_id, id_ejecucion_externa, cantidad_ejecutada,
                                             precio_ejecucion, ejecutada_en, trace_id)
                VALUES (?, ?, 1, 10.0000, ?, ?)
                """, ordenId, idExterno, java.sql.Timestamp.from(INSTANTE), TRAZA);
    }

    private static UUID crearOrden() {
        UUID usuarioId = UUID.randomUUID();
        UUID cuentaId = UUID.randomUUID();
        UUID ordenId = UUID.randomUUID();
        String sufijo = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash)
                VALUES (?, 1, 1, 'SCRUM-44', ?, 'hash')
                """, usuarioId, sufijo + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id) VALUES (?, 1)", usuarioId);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id) VALUES (?, ?)", cuentaId, usuarioId);
        Integer accionId = jdbc.queryForObject("SELECT id FROM accion WHERE ticker = 'AAPL'", Integer.class);
        jdbc.update("""
                INSERT INTO orden (id, cuenta_id, accion_id, tipo_orden_id, estado_orden_id,
                                   creada_por_id, lado, cantidad, trace_id)
                VALUES (?, ?, ?, 1, 1, ?, 'COMPRA', 2, ?)
                """, ordenId, cuentaId, accionId, usuarioId, sufijo);
        ORDENES_CREADAS.add(ordenId);
        CUENTAS_CREADAS.add(cuentaId);
        USUARIOS_CREADOS.add(usuarioId);
        return ordenId;
    }
}
