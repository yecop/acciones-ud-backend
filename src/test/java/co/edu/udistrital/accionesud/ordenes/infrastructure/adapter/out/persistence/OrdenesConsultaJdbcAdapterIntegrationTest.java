package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoCancelableException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import co.edu.udistrital.accionesud.support.PostgresIntegrationSupport;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class OrdenesConsultaJdbcAdapterIntegrationTest extends PostgresIntegrationSupport {
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaccion;
    private static OrdenesJdbcAdapter escritura;
    private static OrdenesConsultaJdbcAdapter consulta;
    private UUID usuarioId;
    private UUID cuentaId;
    private int accionId;

    @BeforeAll
    static void inicializarBase() {
        var fuente = new DriverManagerDataSource(contendor().getJdbcUrl(), contendor().getUsername(),
                contendor().getPassword());
        Flyway.configure().dataSource(fuente).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(fuente);
        transaccion = new TransactionTemplate(new DataSourceTransactionManager(fuente));
        escritura = new OrdenesJdbcAdapter(jdbc);
        consulta = new OrdenesConsultaJdbcAdapter(jdbc);
    }

    @BeforeEach
    void prepararCuenta() {
        usuarioId = UUID.randomUUID();
        cuentaId = UUID.randomUUID();
        String correo = usuarioId + "@example.test";
        jdbc.update("INSERT INTO usuario(id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash) "
                + "VALUES (?, 1, 1, 'Consulta test', ?, 'hash')", usuarioId, correo);
        jdbc.update("INSERT INTO inversionista(usuario_id, nivel_experiencia_id) VALUES (?, 1)", usuarioId);
        jdbc.update("INSERT INTO cuenta_corretaje(id, inversionista_id, saldo_disponible) VALUES (?, ?, 1000.00)",
                cuentaId, usuarioId);
        accionId = jdbc.queryForObject("SELECT id FROM accion WHERE ticker='AAPL'", Integer.class);
    }

    private UUID crearCompra(String clave) {
        return transaccion.execute(status -> escritura.crear(usuarioId, usuarioId, "AAPL", LadoOrden.COMPRA,
                TipoOrden.MARKET, 2, null, null, new BigDecimal("100.00"), new BigDecimal("204.00"),
                Instant.parse("2026-11-30T15:00:00Z"), clave, "huella-" + clave, "trace-prueba",
                null, false, null)).id();
    }

    @Test
    void cancelaCompraLiberaFondosYRegistraHistorial() {
        UUID ordenId = crearCompra("compra-cancelar");
        // Tras crear: saldo_disponible 796.00, saldo_reservado 204.00.

        OrdenResumen cancelada = transaccion.execute(status ->
                consulta.cancelar(usuarioId, usuarioId, ordenId, "trace-cancelar"));

        assertEquals("CANCELADA", cancelada.estado());
        assertEquals(0, new BigDecimal("1000.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, new BigDecimal("0.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(5, jdbc.queryForObject("SELECT estado_orden_id FROM orden WHERE id=?",
                Integer.class, ordenId).intValue());

        List<EntradaHistorialOrden> historial = consulta.historial(usuarioId, ordenId);
        assertEquals(2, historial.size());
        EntradaHistorialOrden ultima = historial.get(historial.size() - 1);
        assertEquals("CANCELADA", ultima.estado());
        assertEquals("Cancelada por el usuario", ultima.motivo());
        assertEquals(usuarioId, ultima.cambiadoPorId());
    }

    @Test
    void cancelaVentaLiberaAccionesReservadas() {
        jdbc.update("INSERT INTO posicion(cuenta_id, accion_id, cantidad, precio_promedio_compra) "
                + "VALUES (?, ?, 8, 90.00)", cuentaId, accionId);
        UUID ordenId = transaccion.execute(status -> escritura.crear(usuarioId, usuarioId, "AAPL",
                LadoOrden.VENTA, TipoOrden.MARKET, 3, null, null, new BigDecimal("100.00"), BigDecimal.ZERO,
                Instant.parse("2026-11-30T15:00:00Z"), "venta-cancelar", "huella-venta", "trace-prueba",
                null, false, null)).id();
        assertEquals(3, jdbc.queryForObject("SELECT cantidad_reservada FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId).intValue());

        transaccion.execute(status -> consulta.cancelar(usuarioId, usuarioId, ordenId, "trace-cancelar"));

        assertEquals(0, jdbc.queryForObject("SELECT cantidad_reservada FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId).intValue());
    }

    @Test
    void rechazaCancelarOrdenEnEstadoNoCancelable() {
        UUID ordenId = crearCompra("compra-ejecucion");
        jdbc.update("UPDATE orden SET estado_orden_id=4 WHERE id=?", ordenId); // EN_EJECUCION

        assertThrows(OrdenNoCancelableException.class, () -> transaccion.execute(status ->
                consulta.cancelar(usuarioId, usuarioId, ordenId, "trace-cancelar")));
        // El saldo reservado sigue intacto.
        assertEquals(0, new BigDecimal("204.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
    }

    @Test
    void cancelarOrdenAjenaLanzaNoEncontrada() {
        UUID ordenId = crearCompra("compra-ajena");
        // Otro inversionista con su propia cuenta: la orden no es suya -> NO_ENCONTRADA.
        UUID otro = UUID.randomUUID();
        UUID cuentaOtro = UUID.randomUUID();
        jdbc.update("INSERT INTO usuario(id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash) "
                + "VALUES (?, 1, 1, 'Otro', ?, 'hash')", otro, otro + "@example.test");
        jdbc.update("INSERT INTO inversionista(usuario_id, nivel_experiencia_id) VALUES (?, 1)", otro);
        jdbc.update("INSERT INTO cuenta_corretaje(id, inversionista_id, saldo_disponible) VALUES (?, ?, 500.00)",
                cuentaOtro, otro);

        assertThrows(OrdenNoEncontradaException.class, () -> transaccion.execute(status ->
                consulta.cancelar(otro, otro, ordenId, "trace-cancelar")));
    }

    @Test
    void listaYFiltraLasOrdenesDelUsuario() {
        crearCompra("compra-a");
        crearCompra("compra-b");

        PaginaOrdenes todas = consulta.listar(usuarioId,
                new FiltroOrdenes(null, null, null, null, null, 0, 20));
        assertEquals(2, todas.totalElementos());
        assertEquals(2, todas.contenido().size());

        PaginaOrdenes porTicker = consulta.listar(usuarioId,
                new FiltroOrdenes(null, "AAPL", LadoOrden.COMPRA, null, null, 0, 20));
        assertEquals(2, porTicker.totalElementos());

        PaginaOrdenes pendientes = consulta.listar(usuarioId,
                new FiltroOrdenes("PENDIENTE", null, null, null, null, 0, 20));
        assertEquals(2, pendientes.totalElementos());

        PaginaOrdenes canceladas = consulta.listar(usuarioId,
                new FiltroOrdenes("CANCELADA", null, null, null, null, 0, 20));
        assertEquals(0, canceladas.totalElementos());
        assertTrue(canceladas.contenido().isEmpty());
    }

    @Test
    void detalleIncluyeMontoReservadoComoTotalYActualizadaEn() {
        UUID ordenId = crearCompra("compra-detalle");
        OrdenResumen resumen = consulta.buscarPorId(usuarioId, ordenId).orElseThrow();
        assertEquals(0, new BigDecimal("204.00").compareTo(resumen.montoReservado()));
        assertEquals("AAPL", resumen.ticker());
        assertEquals("MARKET", resumen.tipo());
    }
}
