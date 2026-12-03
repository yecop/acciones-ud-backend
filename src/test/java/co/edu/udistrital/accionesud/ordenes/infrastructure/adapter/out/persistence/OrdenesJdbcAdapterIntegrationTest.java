package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.domain.exception.ConflictoIdempotenciaException;
import co.edu.udistrital.accionesud.cuenta.domain.exception.FondosInsuficientesException;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.DatosSincronizacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.ordenes.application.service.ReconciliarOrdenesService;
import co.edu.udistrital.accionesud.ordenes.domain.exception.AccionesInsuficientesException;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.support.PostgresIntegrationSupport;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class OrdenesJdbcAdapterIntegrationTest extends PostgresIntegrationSupport {
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaccion;
    private static OrdenesJdbcAdapter adapter;
    private static OrdenProgramadaJdbcAdapter programadas;
    private UUID usuarioId;
    private UUID cuentaId;
    private int accionId;

    @BeforeAll
    static void inicializarBase() {
        var fuente = new DriverManagerDataSource(contendor().getJdbcUrl(), contendor().getUsername(), contendor().getPassword());
        Flyway.configure().dataSource(fuente).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(fuente);
        transaccion = new TransactionTemplate(new DataSourceTransactionManager(fuente));
        adapter = new OrdenesJdbcAdapter(jdbc);
        programadas = new OrdenProgramadaJdbcAdapter(jdbc);
    }

    @BeforeEach
    void prepararCuenta() {
        usuarioId = UUID.randomUUID();
        cuentaId = UUID.randomUUID();
        String correo = usuarioId + "@example.test";
        jdbc.update("INSERT INTO usuario(id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash) "
                + "VALUES (?, 1, 1, 'Orden test', ?, 'hash')", usuarioId, correo);
        jdbc.update("INSERT INTO inversionista(usuario_id, nivel_experiencia_id) VALUES (?, 1)", usuarioId);
        jdbc.update("INSERT INTO cuenta_corretaje(id, inversionista_id, saldo_disponible) VALUES (?, ?, 1000.00)",
                cuentaId, usuarioId);
        accionId = jdbc.queryForObject("SELECT id FROM accion WHERE ticker='AAPL'", Integer.class);
    }

    @Test
    void guardaCompraHistorialReservaEIdempotenciaEnPostgres() {
        var primera = ejecutar(compra("orden-compra-1", "huella-compra-1", new BigDecimal("204.00")));
        var repetida = ejecutar(compra("orden-compra-1", "huella-compra-1", new BigDecimal("204.00")));

        assertEquals(primera.id(), repetida.id());
        assertTrue(repetida.repetida());
        assertEquals(1, contar("orden"));
        assertEquals(1, contar("orden_historial_estado"));
        assertEquals(1, contar("movimiento_fondos"));
        assertEquals(0, new BigDecimal("796.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, new BigDecimal("204.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
    }

    @Test
    void reservaAccionesDisponiblesParaLaVenta() {
        jdbc.update("INSERT INTO posicion(cuenta_id, accion_id, cantidad, precio_promedio_compra) VALUES (?, ?, 8, 90.00)",
                cuentaId, accionId);
        ejecutar(venta("venta-1", "huella-venta-1", 3));
        assertEquals(3, jdbc.queryForObject("SELECT cantidad_reservada FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId));
        assertEquals(1, contar("orden_historial_estado"));
    }

    @Test
    void activaUnaOrdenCondicionalUnaSolaVezYGuardaElPrecioEnElHistorial() {
        UUID ordenId = transaccion.execute(status -> adapter.crear(usuarioId, usuarioId, "AAPL",
                LadoOrden.COMPRA, TipoOrden.STOP_LOSS, 1, null, new BigDecimal("180.00"),
                new BigDecimal("180.00"), new BigDecimal("183.60"),
                Instant.parse("2026-11-30T15:00:00Z"), "stop-activacion", "hash-stop-activacion",
                "trace-creacion", null, false, null)).id();
        assertEquals(1, adapter.buscarPendientesCondicionales().size());

        boolean primera = transaccion.execute(status -> adapter.activarSiPendiente(ordenId,
                new BigDecimal("181.25"), Instant.parse("2026-11-30T15:01:00Z"),
                "trace-activacion", "STOP_LOSS cumplida"));
        boolean repetida = transaccion.execute(status -> adapter.activarSiPendiente(ordenId,
                new BigDecimal("181.30"), Instant.parse("2026-11-30T15:02:00Z"),
                "trace-repetido", "STOP_LOSS cumplida"));

        assertTrue(primera);
        assertEquals(false, repetida);
        assertEquals("ACTIVADA", jdbc.queryForObject("""
                SELECT e.nombre FROM orden o JOIN estado_orden e ON e.id=o.estado_orden_id WHERE o.id=?
                """, String.class, ordenId));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                Integer.class, ordenId));
        assertEquals(0, new BigDecimal("181.25").compareTo(jdbc.queryForObject(
                "SELECT precio_referencia FROM orden_historial_estado WHERE orden_id=? ORDER BY id DESC LIMIT 1",
                BigDecimal.class, ordenId)));
    }

    @Test
    void cancelarCompraLiberaFondosYAgregaHistorialDeFormaAtómica() {
        var creada = ejecutar(compra("cancelar-compra", "huella-cancelar-compra", new BigDecimal("100.00")));
        transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(), usuarioId, "trace-cancelar"));

        assertEquals("CANCELADA", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                Integer.class, creada.id()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM movimiento_fondos WHERE orden_id=? "
                + "AND tipo='LIBERACION' AND trace_id='trace-cancelar'", Integer.class, creada.id()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, new BigDecimal("0.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
    }

    @Test
    void cancelaOrdenPendienteMigradaConClientOrderIdBackfillYLiberaFondos() {
        var creada = ejecutar(compra("cancelar-migrada", "huella-cancelar-migrada", new BigDecimal("100.00")));
        // V16 rellena client_order_id con el UUID de las órdenes anteriores, aunque nunca se enviaran.
        jdbc.update("UPDATE orden SET client_order_id=? WHERE id=?", creada.id().toString(), creada.id());

        transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(), usuarioId,
                "trace-cancelar-migrada"));

        assertEquals("CANCELADA", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                Integer.class, creada.id()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM movimiento_fondos WHERE orden_id=? "
                + "AND tipo='LIBERACION' AND trace_id='trace-cancelar-migrada'", Integer.class, creada.id()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, new BigDecimal("0.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, java.time.Clock.systemUTC());
        assertEquals(0, alpaca.registrarIntento(creada.id().toString(), Instant.parse("2026-11-30T15:02:00Z")));
        assertEquals(0, jdbc.queryForObject("SELECT intentos_envio FROM orden WHERE id=?", Integer.class, creada.id()));
        assertNull(jdbc.queryForObject("SELECT primer_intento_en FROM orden WHERE id=?",
                java.sql.Timestamp.class, creada.id()));
    }

    @Test
    void siLaCancelacionConfirmaMientrasElRegistroEsperaNoSeRegistraElIntento() throws Exception {
        var creada = ejecutar(compra("cancelar-concurrente", "huella-cancelar-concurrente",
                new BigDecimal("100.00")));
        jdbc.update("UPDATE orden SET client_order_id=? WHERE id=?", creada.id().toString(), creada.id());
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, java.time.Clock.systemUTC());
        var cancelacionAplicada = new CountDownLatch(1);
        var permitirCommit = new CountDownLatch(1);
        var intentoIniciado = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);

        try {
            Future<?> cancelacion = executor.submit(() -> transaccion.executeWithoutResult(status -> {
                adapter.cancelar(usuarioId, creada.id(), usuarioId, "trace-cancelacion-concurrente");
                cancelacionAplicada.countDown();
                try {
                    if (!permitirCommit.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("No se liberó la cancelación para confirmar");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Se interrumpió la cancelación", ex);
                }
            }));
            assertTrue(cancelacionAplicada.await(5, TimeUnit.SECONDS));

            Future<Integer> intento = executor.submit(() -> {
                intentoIniciado.countDown();
                return alpaca.registrarIntento(creada.id().toString(), Instant.parse("2026-11-30T15:03:00Z"));
            });
            assertTrue(intentoIniciado.await(5, TimeUnit.SECONDS));
            assertTrue(!intento.isDone(), "el UPDATE del intento debe esperar el bloqueo de cancelar()");

            permitirCommit.countDown();
            cancelacion.get(10, TimeUnit.SECONDS);
            assertEquals(0, intento.get(10, TimeUnit.SECONDS));
            assertEquals("CANCELADA", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                    + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
            assertEquals(0, jdbc.queryForObject("SELECT intentos_envio FROM orden WHERE id=?",
                    Integer.class, creada.id()));
        } finally {
            permitirCommit.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void bloqueaCancelacionCuandoLaOrdenTieneUnIntentoDeEnvioIncierto() {
        var creada = ejecutar(compra("cancelar-incierta", "huella-cancelar-incierta", new BigDecimal("100.00")));
        var intento = java.sql.Timestamp.from(Instant.parse("2026-11-30T15:01:00Z"));
        jdbc.update("UPDATE orden SET client_order_id=?, intentos_envio=1, primer_intento_en=?, "
                        + "ultimo_intento_en=?, estado_externo='unknown' WHERE id=?",
                creada.id().toString(), intento, intento, creada.id());

        assertThrows(co.edu.udistrital.accionesud.ordenes.domain.exception.TransicionOrdenNoPermitidaException.class,
                () -> transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(),
                        usuarioId, "trace-no-cancelar-incierta")));

        assertEquals("PENDIENTE", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                Integer.class, creada.id()));
        assertEquals(0, new BigDecimal("100.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM movimiento_fondos WHERE orden_id=? "
                + "AND tipo='LIBERACION'", Integer.class, creada.id()));
    }

    @Test
    void reconciliacionQueDevuelveOrdenInexistenteNoRevierteUnaCancelacionYaConfirmada() throws Exception {
        var creada = ejecutar(compra("reconciliar-cancelada", "huella-reconciliar-cancelada",
                new BigDecimal("100.00")));
        jdbc.update("UPDATE orden SET client_order_id=? WHERE id=?", creada.id().toString(), creada.id());
        var alpacaRepo = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC()) {
            @Override
            public List<OrdenLocal> pendientesDeSincronizacion() {
                // La consulta real ya no devuelve órdenes sin evidencia de envío (SCRUM-58), así que la
                // carrera no puede darse por esa vía. Se entrega la orden directamente para seguir probando
                // la defensa: una respuesta del broker no puede revertir una cancelación ya confirmada.
                return buscarPorClientOrderId(creada.id().toString()).stream().toList();
            }
        };
        var consultaIniciada = new CountDownLatch(1);
        var permitirRespuesta = new CountDownLatch(1);
        BrokerOrdenesPort brokerLento = new BrokerOrdenesPort() {
            @Override
            public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
                throw new UnsupportedOperationException("El reconciliador solo consulta");
            }

            @Override
            public Optional<OrdenBroker.Respuesta> consultar(String clientOrderId) {
                assertEquals(creada.id().toString(), clientOrderId);
                consultaIniciada.countDown();
                try {
                    if (!permitirRespuesta.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("No se liberó la respuesta del broker");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("Se interrumpió la respuesta simulada del broker", ex);
                }
                return Optional.empty();
            }

            @Override
            public OrdenBroker.Respuesta cancelar(String clientOrderId) {
                throw new UnsupportedOperationException("El reconciliador no cancela en el broker");
            }
        };
        TransaccionPort transaccionSpring = new TransaccionPort() {
            @Override
            public <T> T enTransaccion(java.util.function.Supplier<T> trabajo) {
                return transaccion.execute(status -> trabajo.get());
            }
        };
        var auditoria = new AuditoriaEnMemoriaAdapter();
        var reconciliador = new ReconciliarOrdenesService(transaccionSpring, alpacaRepo, brokerLento,
                id -> List.of(), id -> Optional.empty(), evento -> { }, auditoria, traceId -> { }, Clock.systemUTC());
        var executor = Executors.newSingleThreadExecutor();

        try {
            assertTrue(alpacaRepo.pendientesDeSincronizacion().stream()
                            .anyMatch(orden -> creada.id().toString().equals(orden.clientOrderId())),
                    "la orden creada debe estar en la cola de reconciliación antes de iniciar el worker");
            Future<?> reconciliacion = executor.submit(reconciliador::reconciliar);
            boolean consultaRecibida = consultaIniciada.await(5, TimeUnit.SECONDS);
            if (!consultaRecibida && reconciliacion.isDone()) {
                // No ocultar la causa original si el worker terminó antes de alcanzar el broker simulado.
                reconciliacion.get(10, TimeUnit.SECONDS);
            }
            assertTrue(consultaRecibida, "el reconciliador debe capturar la orden pendiente");

            transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(), usuarioId,
                    "trace-cancelacion-antes-de-respuesta"));
            permitirRespuesta.countDown();
            reconciliacion.get(10, TimeUnit.SECONDS);

            assertEquals("CANCELADA", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                    + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                    Integer.class, creada.id()));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado "
                    + "WHERE orden_id=? AND estado_orden_id=8", Integer.class, creada.id()));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM movimiento_fondos WHERE orden_id=? "
                    + "AND tipo='LIBERACION'", Integer.class, creada.id()));
            assertEquals(0, new BigDecimal("1000.00").compareTo(jdbc.queryForObject(
                    "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
            assertEquals(0, new BigDecimal("0.00").compareTo(jdbc.queryForObject(
                    "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        } finally {
            permitirRespuesta.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void respuestaExitosaTardiaDelBrokerNoSobrescribeCancelacionNiPersisteFills() {
        var creada = ejecutar(compra("respuesta-tardia-cancelada", "huella-respuesta-tardia-cancelada",
                new BigDecimal("100.00")));
        jdbc.update("UPDATE orden SET client_order_id=? WHERE id=?", creada.id().toString(), creada.id());
        var alpacaRepo = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());
        transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(), usuarioId,
                "trace-cancelacion-respuesta-tardia"));

        var guardado = alpacaRepo.guardar(new DatosSincronizacion(creada.id().toString(), "broker-tardio",
                        EstadoExterno.FILLED, OrdenBroker.Estado.EJECUTADA, 1, new BigDecimal("100.00"), null,
                        List.of(new FillReal("fill-tardio", 1, new BigDecimal("100.00"),
                                Instant.parse("2026-11-30T15:04:00Z"))),
                        "trace-respuesta-tardia", Instant.parse("2026-11-30T15:04:01Z")));

        assertFalse(guardado.estadoActualizado());
        assertEquals("CANCELADA", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                Integer.class, creada.id()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orden_ejecucion WHERE orden_id=?",
                Integer.class, creada.id()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM transaccion WHERE orden_id=?",
                Integer.class, creada.id()));
    }

    @Test
    void cancelarVentaLiberaAccionesReservadas() {
        jdbc.update("INSERT INTO posicion(cuenta_id, accion_id, cantidad, precio_promedio_compra) VALUES (?, ?, 8, 90.00)",
                cuentaId, accionId);
        var creada = ejecutar(venta("cancelar-venta", "huella-cancelar-venta", 3));
        transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(), usuarioId, "trace-cancelar"));

        assertEquals(0, jdbc.queryForObject("SELECT cantidad_reservada FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId));
        assertEquals("CANCELADA", jdbc.queryForObject("SELECT e.nombre FROM orden o JOIN estado_orden e "
                + "ON e.id=o.estado_orden_id WHERE o.id=?", String.class, creada.id()));
    }

    @Test
    void listaOrdenesPorPropietarioConFiltrosYPaginacion() {
        ejecutar(compra("listar-a", "huella-listar-a", new BigDecimal("100.00")));
        ejecutar(compra("listar-b", "huella-listar-b", new BigDecimal("100.00")));
        var pagina = adapter.listar(usuarioId, "PENDIENTE", "AAPL", null, null, 0, 1);

        assertEquals(1, pagina.contenido().size());
        assertEquals(2, pagina.totalElementos());
        assertEquals(2, pagina.totalPaginas());
        assertEquals(0, adapter.listar(UUID.randomUUID(), null, null, null, null, 0, 10).totalElementos());
    }

    @Test
    void consultasHistorialYTransaccionesVerificanTitularidad() {
        var creada = ejecutar(compra("consultar-trazabilidad", "huella-consultar-trazabilidad",
                new BigDecimal("100.00")));
        var historial = adapter.historial(usuarioId, creada.id(), 0, 10);
        var transacciones = adapter.transacciones(usuarioId, creada.id(), 0, 10);

        assertEquals(1, historial.totalElementos());
        assertEquals(usuarioId, historial.contenido().get(0).cambiadoPorId());
        assertEquals(0, transacciones.totalElementos());
        assertThrows(co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException.class,
                () -> adapter.historial(UUID.randomUUID(), creada.id(), 0, 10));
        assertThrows(co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException.class,
                () -> adapter.transacciones(UUID.randomUUID(), creada.id(), 0, 10));
    }

    @Test
    void noPermiteCancelarOrdenDeOtroUsuarioNiOrdenNoPendiente() {
        var creada = ejecutar(compra("cancelar-no-propietario", "huella-no-propietario", new BigDecimal("100.00")));
        assertThrows(co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException.class,
                () -> transaccion.executeWithoutResult(status -> adapter.cancelar(UUID.randomUUID(), creada.id(),
                        usuarioId, "trace-cancelar")));
        transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(), usuarioId, "trace-cancelar"));
        assertThrows(co.edu.udistrital.accionesud.ordenes.domain.exception.TransicionOrdenNoPermitidaException.class,
                () -> transaccion.executeWithoutResult(status -> adapter.cancelar(usuarioId, creada.id(),
                        usuarioId, "trace-cancelar")));
    }

    @Test
    void persisteLaAperturaProgramadaCuandoLaOrdenSeEncola() {
        Instant apertura = Instant.parse("2026-12-01T14:30:00Z");
        var creada = transaccion.execute(status -> adapter.crear(usuarioId, usuarioId, "AAPL", LadoOrden.COMPRA,
                TipoOrden.MARKET, 1, null, null, new BigDecimal("100.00"), new BigDecimal("100.00"),
                Instant.parse("2026-11-30T20:00:00Z"), "orden-encolada", "huella-encolada",
                "trace-prueba", null, true, apertura));
        assertEquals(apertura, creada.programadaPara());
        assertEquals("America/New_York", creada.zonaHoraria());
        assertEquals(java.time.ZonedDateTime.ofInstant(apertura, java.time.ZoneId.of("America/New_York")),
                co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto.OrdenCreadaResponse
                        .desde(creada).programadaParaLocal());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("SELECT encolada FROM orden WHERE cuenta_id=?",
                Boolean.class, cuentaId));
        assertEquals(apertura, jdbc.queryForObject("SELECT programada_para FROM orden WHERE cuenta_id=?",
                java.time.OffsetDateTime.class, cuentaId).toInstant());
    }

    @Test
    void reclamoConcurrenteDeOrdenProgramadaEsAtomicoYDejaTrazabilidad() throws Exception {
        Instant apertura = Instant.parse("2026-12-01T14:30:00Z");
        var creada = transaccion.execute(status -> adapter.crear(usuarioId, usuarioId, "AAPL",
                LadoOrden.COMPRA, TipoOrden.MARKET, 1, null, null, new BigDecimal("100.00"),
                new BigDecimal("100.00"), Instant.parse("2026-11-30T20:00:00Z"),
                "orden-programada-claim", "huella-programada-claim", "trace-programada", null,
                true, apertura));
        Instant marcaDespacho = apertura.plusSeconds(30);
        Instant reclamarDespuesDe = marcaDespacho.minusSeconds(120);
        var programada = programadas.listarPendientes().stream()
                .filter(orden -> orden.id().equals(creada.id())).findFirst().orElseThrow();

        CountDownLatch inicio = new CountDownLatch(1);
        var ejecutor = Executors.newFixedThreadPool(2);
        boolean primerReclamo;
        boolean segundoReclamo;
        try {
            Callable<Boolean> reclamo = () -> {
                inicio.await();
                return transaccion.execute(status -> programadas.reclamar(
                        creada.id(), programada.programadaPara(), reclamarDespuesDe,
                        marcaDespacho, "trace-programada"));
            };
            var uno = ejecutor.submit(reclamo);
            var dos = ejecutor.submit(reclamo);
            inicio.countDown();
            primerReclamo = uno.get(10, TimeUnit.SECONDS);
            segundoReclamo = dos.get(10, TimeUnit.SECONDS);
        } finally {
            ejecutor.shutdownNow();
        }
        assertTrue(primerReclamo ^ segundoReclamo);
        assertEquals(Boolean.TRUE, transaccion.execute(status -> programadas.completar(
                creada.id(), marcaDespacho, 11, "trace-programada")));

        assertEquals(Boolean.FALSE, jdbc.queryForObject("SELECT encolada FROM orden WHERE id=?",
                Boolean.class, creada.id()));
        assertEquals(Integer.valueOf(11), jdbc.queryForObject("SELECT estado_orden_id FROM orden WHERE id=?",
                Integer.class, creada.id()));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id=?",
                Integer.class, creada.id()));
    }

    @Test
    void claveRepetidaConOtroContenidoDevuelveConflictoSinDuplicar() {
        ejecutar(compra("misma-clave", "huella-original", new BigDecimal("100.00")));
        assertThrows(ConflictoIdempotenciaException.class,
                () -> ejecutar(compra("misma-clave", "huella-distinta", new BigDecimal("100.00"))));
        assertEquals(1, contar("orden"));
        assertEquals(1, contar("orden_historial_estado"));
        assertEquals(1, contar("movimiento_fondos"));
    }

    @Test
    void reservaFallidaRevierteOrdenYEstadoInicial() {
        assertThrows(AccionesInsuficientesException.class,
                () -> ejecutar(venta("sin-acciones", "huella-sin-acciones", 1)));
        assertEquals(0, contar("orden"));
        assertEquals(0, contar("orden_historial_estado"));
        assertEquals(0, contar("movimiento_fondos"));
    }

    @Test
    void fondosInsuficientesRevierteOrdenReservaYEstadoInicial() {
        assertThrows(FondosInsuficientesException.class,
                () -> ejecutar(compra("sin-fondos", "huella-sin-fondos", new BigDecimal("1200.00"))));
        assertEquals(0, contar("orden"));
        assertEquals(0, contar("orden_historial_estado"));
        assertEquals(0, contar("movimiento_fondos"));
        assertEquals(0, new BigDecimal("1000.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, new BigDecimal("0.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
    }

    @Test
    void fallaPosteriorALaCreacionRevierteOrdenHistorialYReserva() {
        assertThrows(IllegalStateException.class, () -> transaccion.execute(status -> {
            adapter.crear(usuarioId, usuarioId, "AAPL", LadoOrden.COMPRA, TipoOrden.MARKET, 1,
                    null, null, new BigDecimal("100.00"), new BigDecimal("204.00"),
                    Instant.parse("2026-11-30T15:00:00Z"), "rollback-final", "huella-rollback",
                    "trace-prueba", null, false, null);
            throw new IllegalStateException("Fallo posterior simulado para comprobar rollback");
        }));
        assertEquals(0, contar("orden"));
        assertEquals(0, contar("orden_historial_estado"));
        assertEquals(0, contar("movimiento_fondos"));
        assertEquals(0, new BigDecimal("1000.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
        assertEquals(0, new BigDecimal("0.00").compareTo(jdbc.queryForObject(
                "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", BigDecimal.class, cuentaId)));
    }

    @Test
    void dosSolicitudesConcurrentesConLaMismaClaveCreanUnaSolaOrden() throws Exception {
        CountDownLatch inicio = new CountDownLatch(1);
        var ejecutor = Executors.newFixedThreadPool(2);
        try {
            Callable<?> solicitud = () -> {
                inicio.await();
                return ejecutar(compra("concurrente", "huella-concurrente", new BigDecimal("100.00")));
            };
            var una = ejecutor.submit(solicitud);
            var dos = ejecutor.submit(solicitud);
            inicio.countDown();
            una.get(15, TimeUnit.SECONDS);
            dos.get(15, TimeUnit.SECONDS);
            assertEquals(1, contar("orden"));
            assertEquals(1, contar("orden_historial_estado"));
            assertEquals(1, contar("movimiento_fondos"));
        } finally {
            ejecutor.shutdownNow();
        }
    }

    @Test
    void unaOrdenCreadaConElMercadoAbiertoEntraALaColaDeDespachoYSaleAlCompletarse() {
        UUID ordenId = ejecutar(compra("abierto-1", "huella-abierto-1", new BigDecimal("100.00"))).id();

        var enCola = programadas.listarPendientes().stream()
                .filter(o -> o.id().equals(ordenId)).findFirst().orElseThrow();
        assertNull(enCola.programadaPara());
        Instant marca = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        assertEquals(Boolean.TRUE, transaccion.execute(status -> programadas.reclamar(
                ordenId, null, marca.minusSeconds(120), marca, "trace-abierto")));
        assertEquals(Boolean.TRUE, transaccion.execute(status -> programadas.completar(
                ordenId, marca, null, "trace-abierto")));
        assertTrue(programadas.listarPendientes().stream().noneMatch(o -> o.id().equals(ordenId)));
        assertEquals(Boolean.FALSE, jdbc.queryForObject(
                "SELECT encolada FROM orden WHERE id=?", Boolean.class, ordenId));
    }

    @Test
    void unaCondicionalSoloEntraALaColaCuandoSeActiva() {
        UUID ordenId = transaccion.execute(status -> adapter.crear(usuarioId, usuarioId, "AAPL",
                LadoOrden.COMPRA, TipoOrden.STOP_LOSS, 1, null, new BigDecimal("180.00"),
                new BigDecimal("180.00"), new BigDecimal("183.60"),
                Instant.parse("2026-11-30T15:00:00Z"), "stop-cola", "hash-stop-cola",
                "trace-creacion", null, false, null)).id();
        assertTrue(programadas.listarPendientes().stream().noneMatch(o -> o.id().equals(ordenId)));

        transaccion.execute(status -> adapter.activarSiPendiente(ordenId, new BigDecimal("181.00"),
                Instant.parse("2026-11-30T15:05:00Z"), "trace-activacion", "condicion cumplida"));

        var enCola = programadas.listarPendientes().stream()
                .filter(o -> o.id().equals(ordenId)).findFirst().orElseThrow();
        assertEquals(12, enCola.estadoId());
    }

    // ---------------------------------------------------------------- liquidación de órdenes

    @Test
    void unaCompraEjecutadaEnAlpacaSumaLaPosicionCobraLaComisionYDevuelveElSobrante() {
        UUID ordenId = crearOrden(LadoOrden.COMPRA, 2, new BigDecimal("204.00"), null, "liq-compra");
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());

        // 2 x 99.00 = 198.00; comisión 2 % = 3.96; total cobrado 201.96 de los 204.00 reservados.
        transaccion.execute(status -> alpaca.guardar(ejecutada(ordenId, EstadoExterno.FILLED, 2, "99.00")));
        transaccion.execute(status -> alpaca.guardar(ejecutada(ordenId, EstadoExterno.FILLED, 2, "99.00")));

        assertSaldo("798.04", "0.00");
        assertEquals(2, jdbc.queryForObject("SELECT cantidad FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId));
        assertDecimal("99.0000", "SELECT precio_promedio_compra FROM posicion WHERE cuenta_id=? AND accion_id=?",
                cuentaId, accionId);
        assertDecimal("3.96", "SELECT monto_total FROM comision WHERE orden_id=?", ordenId);
        assertDecimal("3.96", "SELECT monto_plataforma FROM comision WHERE orden_id=?", ordenId);
        assertDecimal("0.00", "SELECT monto_comisionista FROM comision WHERE orden_id=?", ordenId);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM movimiento_fondos WHERE orden_id=? "
                + "AND tipo='LIQUIDACION'", Integer.class, ordenId));
    }

    @Test
    void unaCompraQueExpiraSinEjecutarseDevuelveTodaLaReserva() {
        UUID ordenId = crearOrden(LadoOrden.COMPRA, 2, new BigDecimal("204.00"), null, "liq-expira");
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());

        transaccion.execute(status -> alpaca.guardar(new DatosSincronizacion(ordenId.toString(), "alp-exp",
                EstadoExterno.EXPIRED, OrdenBroker.Estado.EXPIRADA, 0, null, null, List.of(), "trace-exp",
                Instant.now())));

        assertSaldo("1000.00", "0.00");
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM posicion WHERE cuenta_id=?",
                Integer.class, cuentaId));
    }

    @Test
    void unaCompraRechazadaPorElBrokerDevuelveLaReserva() {
        UUID ordenId = crearOrden(LadoOrden.COMPRA, 2, new BigDecimal("204.00"), null, "liq-rechazo");
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());

        transaccion.executeWithoutResult(status -> alpaca.marcarRechazo(ordenId.toString(), "sin fondos",
                "trace-rechazo"));

        assertSaldo("1000.00", "0.00");
    }

    @Test
    void unaCompraEjecutadaAMediasYCanceladaLiquidaLoEjecutadoYDevuelveElResto() {
        UUID ordenId = crearOrden(LadoOrden.COMPRA, 2, new BigDecimal("204.00"), null, "liq-parcial");
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());

        transaccion.execute(status -> alpaca.guardar(ejecutada(ordenId, EstadoExterno.PARTIALLY_FILLED, 1, "99.00")));
        assertSaldo("796.00", "103.02"); // se cobraron 99.00 + 1.98; el resto sigue reservado
        transaccion.execute(status -> alpaca.guardar(new DatosSincronizacion(ordenId.toString(), "alp-" + ordenId,
                EstadoExterno.CANCELED, OrdenBroker.Estado.CANCELADA, 1, new BigDecimal("99.00"), null, List.of(),
                "trace-cancelada", Instant.now())));

        assertSaldo("899.02", "0.00");
        assertEquals(1, jdbc.queryForObject("SELECT cantidad FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId));
    }

    @Test
    void unaVentaEjecutadaAbonaElNetoYDescuentaLasAcciones() {
        jdbc.update("INSERT INTO posicion(cuenta_id, accion_id, cantidad, precio_promedio_compra) "
                + "VALUES (?, ?, 8, 90.00)", cuentaId, accionId);
        UUID ordenId = crearOrden(LadoOrden.VENTA, 3, BigDecimal.ZERO, null, "liq-venta");
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());

        // 3 x 110.00 = 330.00; comisión 6.60; se abonan 323.40.
        transaccion.execute(status -> alpaca.guardar(ejecutada(ordenId, EstadoExterno.FILLED, 3, "110.00")));

        assertSaldo("1323.40", "0.00");
        assertEquals(5, jdbc.queryForObject("SELECT cantidad FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId));
        assertEquals(0, jdbc.queryForObject("SELECT cantidad_reservada FROM posicion WHERE cuenta_id=? "
                + "AND accion_id=?", Integer.class, cuentaId, accionId));
    }

    @Test
    void conComisionistaLaComisionSeRepartePorLosParametros() {
        UUID comisionista = UUID.randomUUID();
        jdbc.update("INSERT INTO usuario(id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash) "
                + "VALUES (?, 2, 1, 'Comisionista', ?, 'hash')", comisionista, comisionista + "@example.test");
        jdbc.update("INSERT INTO comisionista(usuario_id, numero_licencia, entidad_certificadora, "
                + "certificado_desde) VALUES (?, ?, 'AMV', DATE '2026-01-01')", comisionista, "LIC-" + comisionista);
        UUID ordenId = crearOrden(LadoOrden.COMPRA, 2, new BigDecimal("204.00"), comisionista, "liq-reparto");
        var alpaca = new OrdenAlpacaJdbcAdapter(jdbc, Clock.systemUTC());

        transaccion.execute(status -> alpaca.guardar(ejecutada(ordenId, EstadoExterno.FILLED, 2, "99.00")));

        // 3.96 de comisión: 60 % plataforma (2.38) y 40 % comisionista (1.58).
        assertDecimal("3.96", "SELECT monto_total FROM comision WHERE orden_id=?", ordenId);
        assertDecimal("2.38", "SELECT monto_plataforma FROM comision WHERE orden_id=?", ordenId);
        assertDecimal("1.58", "SELECT monto_comisionista FROM comision WHERE orden_id=?", ordenId);
        assertEquals(comisionista, jdbc.queryForObject("SELECT comisionista_id FROM comision WHERE orden_id=?",
                UUID.class, ordenId));
    }

    @Test
    void elBrokerSimuladoLiquidaAlCompletarElDespachoConElPrecioDeReferencia() {
        UUID ordenId = ejecutar(compra("liq-simulado", "huella-liq-simulado", new BigDecimal("102.00"))).id();
        Instant marca = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        transaccion.execute(status -> programadas.reclamar(ordenId, null, marca.minusSeconds(120), marca, "t"));
        transaccion.execute(status -> programadas.completar(ordenId, marca, 11, "t"));

        // 1 x 100.00 + 2.00 de comisión = 102.00: se consume justo lo reservado.
        assertSaldo("898.00", "0.00");
        assertEquals(1, jdbc.queryForObject("SELECT cantidad FROM posicion WHERE cuenta_id=? AND accion_id=?",
                Integer.class, cuentaId, accionId));
        assertDecimal("2.00", "SELECT monto_total FROM comision WHERE orden_id=?", ordenId);
    }

    private UUID crearOrden(LadoOrden lado, int cantidad, BigDecimal reserva, UUID comisionista, String clave) {
        UUID id = transaccion.execute(status -> adapter.crear(usuarioId, usuarioId, "AAPL", lado, TipoOrden.MARKET,
                cantidad, null, null, new BigDecimal("100.00"), reserva, Instant.parse("2026-11-30T15:00:00Z"),
                clave, "huella-" + clave, "trace-" + clave, comisionista, false, null)).id();
        jdbc.update("UPDATE orden SET client_order_id=? WHERE id=?", id.toString(), id);
        return id;
    }

    private static DatosSincronizacion ejecutada(UUID ordenId, EstadoExterno estado, int cantidad, String precio) {
        return new DatosSincronizacion(ordenId.toString(), "alp-" + ordenId, estado, OrdenBroker.Estado.EJECUTADA,
                cantidad, new BigDecimal(precio), null,
                List.of(new FillReal("fill-" + ordenId, cantidad, new BigDecimal(precio), Instant.now())),
                "trace-fill", Instant.now());
    }

    private void assertSaldo(String disponible, String reservado) {
        assertDecimal(disponible, "SELECT saldo_disponible FROM cuenta_corretaje WHERE id=?", cuentaId);
        assertDecimal(reservado, "SELECT saldo_reservado FROM cuenta_corretaje WHERE id=?", cuentaId);
    }

    private void assertDecimal(String esperado, String sql, Object... args) {
        BigDecimal valor = jdbc.queryForObject(sql, BigDecimal.class, args);
        assertEquals(0, new BigDecimal(esperado).compareTo(valor), sql + " devolvió " + valor);
    }

    private co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada ejecutar(Solicitud solicitud) {
        return transaccion.execute(status -> adapter.crear(usuarioId, usuarioId, "AAPL", solicitud.lado(),
                TipoOrden.MARKET, solicitud.cantidad(), null, null, new BigDecimal("100.00"), solicitud.reserva(),
                Instant.parse("2026-11-30T15:00:00Z"), solicitud.clave(), solicitud.huella(), "trace-prueba",
                null, false, null));
    }

    private Solicitud compra(String clave, String huella, BigDecimal reserva) {
        return new Solicitud(LadoOrden.COMPRA, 1, clave, huella, reserva);
    }

    private Solicitud venta(String clave, String huella, int cantidad) {
        return new Solicitud(LadoOrden.VENTA, cantidad, clave, huella, BigDecimal.ZERO);
    }

    private int contar(String tabla) {
        return jdbc.queryForObject("SELECT count(*) FROM " + tabla + " WHERE " + (tabla.equals("orden")
                ? "cuenta_id='" + cuentaId + "'" : tabla.equals("orden_historial_estado")
                ? "orden_id IN (SELECT id FROM orden WHERE cuenta_id='" + cuentaId + "')"
                : "cuenta_id='" + cuentaId + "'"), Integer.class);
    }

    private record Solicitud(LadoOrden lado, int cantidad, String clave, String huella, BigDecimal reserva) { }
}
