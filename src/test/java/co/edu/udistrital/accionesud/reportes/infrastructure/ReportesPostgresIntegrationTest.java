package co.edu.udistrital.accionesud.reportes.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesRepositoryPort;
import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesSnapshotPort;
import co.edu.udistrital.accionesud.reportes.application.service.ReportesService;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** SCRUM-49: alcance por rol, periodos, agregados y P&L sobre PostgreSQL real. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ReportesPostgresIntegrationTest extends PostgresSpringSupport {
    private static final Instant DESDE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant HASTA = Instant.parse("2026-02-01T00:00:00Z");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.auth.demo.habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.actualizador-habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.cache.tipo", () -> "memoria");
        registry.add("management.health.redis.enabled", () -> "false");
    }

    @Autowired MockMvc mvc;
    @Autowired ReportesSnapshotPort snapshot;
    @Autowired ReportesRepositoryPort reportesRepository;
    @Autowired AccesoComisionistaPort acceso;

    private UUID inversionista;
    private UUID otraInversionista;
    private UUID comisionista;
    private UUID otroComisionista;
    private UUID admin;
    private UUID cuenta;
    private UUID otraCuenta;

    @BeforeEach
    void preparar() {
        inversionista = crearInversionista("Laura");
        otraInversionista = crearInversionista("Ana");
        comisionista = crearComisionista("Carlos");
        otroComisionista = crearComisionista("Diana");
        admin = crearUsuario("Admin", 3);
        cuenta = crearCuenta(inversionista);
        otraCuenta = crearCuenta(otraInversionista);
        asociar(comisionista, inversionista, true);
        asociar(otroComisionista, otraInversionista, true);
    }

    @AfterEach
    void limpiar() {
        if (cuenta == null || otraCuenta == null) return;
        jdbc.update("DELETE FROM comision WHERE transaccion_id IN (SELECT t.id FROM transaccion t "
                + "JOIN orden o ON o.id=t.orden_id WHERE o.cuenta_id IN (?,?))", cuenta, otraCuenta);
        jdbc.update("DELETE FROM transaccion WHERE orden_id IN (SELECT id FROM orden WHERE cuenta_id IN (?,?))",
                cuenta, otraCuenta);
        jdbc.update("DELETE FROM movimiento_fondos WHERE cuenta_id IN (?,?)", cuenta, otraCuenta);
        jdbc.update("DELETE FROM orden WHERE cuenta_id IN (?,?)", cuenta, otraCuenta);
        jdbc.update("DELETE FROM asignacion_comisionista WHERE inversionista_id IN (?,?) "
                + "OR comisionista_id IN (?,?)", inversionista, otraInversionista, comisionista, otroComisionista);
        jdbc.update("DELETE FROM cuenta_corretaje WHERE id IN (?,?)", cuenta, otraCuenta);
        jdbc.update("DELETE FROM inversionista WHERE usuario_id IN (?,?)", inversionista, otraInversionista);
        jdbc.update("DELETE FROM comisionista WHERE usuario_id IN (?,?)", comisionista, otroComisionista);
        jdbc.update("DELETE FROM usuario WHERE id IN (?,?,?,?,?)", inversionista, otraInversionista,
                comisionista, otroComisionista, admin);
    }

    @Test
    void reportesRespetanRolYAlcanceDeCuenta() throws Exception {
        insertarOrden(cuenta, inversionista, null, "COMPRA", 1, fecha("2026-01-05T12:00:00Z"), "INV-1");
        insertarOrden(otraCuenta, otraInversionista, null, "COMPRA", 1, fecha("2026-01-05T12:00:00Z"), "INV-2");

        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordenes.totalRegistros").value(1));
        reporteComisionista(comisionista, inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordenes.totalRegistros").value(1));
        reporteComisionista(comisionista, otraInversionista, DESDE, HASTA).andExpect(status().isNotFound());
        jdbc.update("UPDATE asignacion_comisionista SET finalizada_en=? WHERE comisionista_id=? AND inversionista_id=?",
                Timestamp.from(HASTA), comisionista, inversionista);
        reporteComisionista(comisionista, inversionista, DESDE, HASTA).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reportes/usuario").with(user(admin.toString()).roles("ADMIN"))
                        .param("desde", DESDE.toString()).param("hasta", HASTA.toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void comisionistaVeMovimientosAnterioresAlInicioDeLaRelacion() throws Exception {
        jdbc.update("UPDATE asignacion_comisionista SET asignada_en=? WHERE comisionista_id=? AND inversionista_id=?",
                Timestamp.from(DESDE.plusSeconds(3600)), comisionista, inversionista);
        insertarMovimiento(cuenta, "DEPOSITO", "COMPLETADO", "10.00", "2026-01-01T00:15:00Z",
                "2026-01-01T00:30:00Z");

        reporteComisionista(comisionista, inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.movimientos.totalRegistros").value(1))
                .andExpect(jsonPath("$.movimientos.montoCompletado").value("10.00"));
    }

    @Test
    void reporteJSONContieneGruposYAgregados() throws Exception {
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.desde").value(DESDE.toString()))
                .andExpect(jsonPath("$.hasta").value(HASTA.toString()))
                .andExpect(jsonPath("$.cuentaId").value(cuenta.toString()))
                .andExpect(jsonPath("$.ordenes.registros").isArray())
                .andExpect(jsonPath("$.transacciones.registros").isArray())
                .andExpect(jsonPath("$.comisiones.registros").isArray())
                .andExpect(jsonPath("$.movimientos.registros").isArray())
                .andExpect(jsonPath("$.resumenPorDia").isArray())
                .andExpect(jsonPath("$.resumenPorDia").isEmpty())
                .andExpect(jsonPath("$.gananciaPerdidaRealizada.real").value("0.00"));
    }

    @Test
    void totalesCoincidenConLasFilasFuente() throws Exception {
        UUID buy = ordenConTransaccion(cuenta, inversionista, comisionista, "COMPRA", 2,
                "2026-01-03T00:00:00Z", "10.00", false, "0.40", "0.24", "0.16", "2026-01-04T00:00:00Z");
        UUID simulated = ordenConTransaccion(cuenta, inversionista, null, "COMPRA", 1,
                "2026-01-03T01:00:00Z", "20.00", true, null, null, null, null);
        insertarMovimiento(cuenta, "DEPOSITO", "COMPLETADO", "15.00", "2026-01-03T03:00:00Z",
                "2026-01-03T04:00:00Z");
        mvc.perform(reporteUsuarioBuilder(inversionista, DESDE, HASTA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transacciones.totalRegistros").value(2))
                .andExpect(jsonPath("$.transacciones.volumenBrutoReal").value("20.00"))
                .andExpect(jsonPath("$.transacciones.volumenBrutoSimulado").value("20.00"))
                .andExpect(jsonPath("$.comisiones.totalRegistros").value(1))
                .andExpect(jsonPath("$.comisiones.total").value("0.40"))
                .andExpect(jsonPath("$.comisiones.plataforma").value("0.24"))
                .andExpect(jsonPath("$.comisiones.comisionista").value("0.16"))
                .andExpect(jsonPath("$.movimientos.montoCompletado").value("15.00"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transaccion WHERE orden_id IN (?, ?)", Integer.class,
                buy, simulated)).isEqualTo(2);
    }

    @Test
    void agregadosNoCambianAlPaginar() throws Exception {
        for (int i = 0; i < 4; i++) {
            insertarOrden(cuenta, inversionista, null, "COMPRA", 1,
                    fecha("2026-01-05T0" + i + ":00:00Z"), "PAGE-" + i);
        }
        var page0 = reporteUsuarioBuilder(inversionista, DESDE, HASTA).param("tamano", "2").param("pagina", "0");
        var page1 = reporteUsuarioBuilder(inversionista, DESDE, HASTA).param("tamano", "2").param("pagina", "1");
        String a = mvc.perform(page0).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String b = mvc.perform(page1).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(a, "$.ordenes.registros.length()")).isEqualTo(2);
        assertThat((Integer) JsonPath.read(b, "$.ordenes.registros.length()")).isEqualTo(2);
        assertThat((Object) JsonPath.read(a, "$.ordenes.totalRegistros")).isEqualTo((Object) JsonPath.read(b, "$.ordenes.totalRegistros"));
        assertThat((Object) JsonPath.read(a, "$.ordenes.porEstado")).isEqualTo((Object) JsonPath.read(b, "$.ordenes.porEstado"));
        assertThat((Object) JsonPath.read(a, "$.ordenes.registros[0].id")).isNotEqualTo((Object) JsonPath.read(b, "$.ordenes.registros[0].id"));
    }

    @Test
    void lecturaConcurrenteConservaUnSnapshot() throws Exception {
        int before = snapshot.repetir(() -> {
            Integer inicio = jdbc.queryForObject("SELECT count(*) FROM orden WHERE cuenta_id=?", Integer.class, cuenta);
            CountDownLatch continuar = new CountDownLatch(1);
            var executor = Executors.newSingleThreadExecutor();
            try {
                var insercion = executor.submit(() -> {
                    assertThat(continuar.await(5, TimeUnit.SECONDS)).isTrue();
                    insertarOrden(cuenta, inversionista, null, "COMPRA", 1,
                            fecha("2026-01-06T12:00:00Z"), "SNAPSHOT");
                    return null;
                });
                continuar.countDown();
                insercion.get(5, TimeUnit.SECONDS);
                Integer fin = jdbc.queryForObject("SELECT count(*) FROM orden WHERE cuenta_id=?", Integer.class, cuenta);
                assertThat(fin).isEqualTo(inicio);
                return inicio;
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            } finally {
                executor.shutdownNow();
            }
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orden WHERE cuenta_id=?", Integer.class, cuenta))
                .isEqualTo(before + 1);
    }

    @Test
    void terminacionConcurrenteDeRelacionNoMezclaAutorizacionYDatos() throws Exception {
        insertarOrden(cuenta, inversionista, comisionista, "COMPRA", 1, fecha("2026-01-07T12:00:00Z"), "REL-RACE");
        ReportesService service = new ReportesService(reportesRepository, snapshot, new AccesoComisionistaPort() {
            @Override public boolean puedeAcceder(UUID comId, UUID invId) {
                boolean autorizado = acceso.puedeAcceder(comId, invId);
                var executor = Executors.newSingleThreadExecutor();
                try {
                    executor.submit(() -> jdbc.update("UPDATE asignacion_comisionista SET finalizada_en=now() WHERE comisionista_id=? AND inversionista_id=?",
                            comId, invId)).get(5, TimeUnit.SECONDS);
                } catch (Exception ex) { throw new IllegalStateException(ex); }
                finally { executor.shutdownNow(); }
                return autorizado;
            }
            @Override public java.util.Optional<UUID> comisionistaVigenteDe(UUID id) { return acceso.comisionistaVigenteDe(id); }
        });
        Map<String, Object> result = service.deComisionista(comisionista, inversionista, DESDE, HASTA, 0, 50);
        assertThat((Object) JsonPath.read(result, "$.ordenes.totalRegistros")).isEqualTo(1L);
        assertThat(acceso.puedeAcceder(comisionista, inversionista)).isFalse();
    }

    @Test
    void periodoUTCIncluyeDesdeYExcluyeHasta() throws Exception {
        insertarOrden(cuenta, inversionista, null, "COMPRA", 1, DESDE, "FROM");
        insertarOrden(cuenta, inversionista, null, "COMPRA", 1, HASTA, "UNTIL");
        var response = mvc.perform(get("/api/v1/reportes/usuario").with(user(inversionista.toString()).roles("INVERSIONISTA"))
                        .param("desde", "2025-12-31T19:00:00-05:00").param("hasta", HASTA.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Object) JsonPath.read(response, "$.ordenes.totalRegistros")).isEqualTo(1);
    }

    @Test
    void periodoVacioDevuelveCeros() throws Exception {
        reporteUsuario(inversionista, HASTA, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordenes.totalRegistros").value(0))
                .andExpect(jsonPath("$.ordenes.registros").isEmpty())
                .andExpect(jsonPath("$.transacciones.volumenBrutoReal").value("0.00"))
                .andExpect(jsonPath("$.resumenPorDia").isEmpty());
    }

    @Test
    void parametrosPeriodoInvalidosSeRechazan() throws Exception {
        mvc.perform(get("/api/v1/reportes/usuario").with(user(inversionista.toString()).roles("INVERSIONISTA"))
                        .param("desde", HASTA.toString()).param("hasta", DESDE.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
        mvc.perform(get("/api/v1/reportes/usuario").with(user(inversionista.toString()).roles("INVERSIONISTA"))
                        .param("desde", "not-a-date").param("hasta", HASTA.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
        mvc.perform(get("/api/v1/reportes/usuario").with(user(inversionista.toString()).roles("INVERSIONISTA")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
    }

    @Test
    void movimientosSoloSumanCompletados() throws Exception {
        insertarMovimiento(cuenta, "DEPOSITO", "COMPLETADO", "100.00", "2026-01-03T00:00:00Z", "2026-01-03T01:00:00Z");
        insertarMovimiento(cuenta, "RETIRO", "COMPLETADO", "100.00", "2026-01-03T00:30:00Z", "2026-01-03T01:30:00Z");
        insertarMovimiento(cuenta, "RESERVA", "COMPLETADO", "40.00", "2026-01-03T00:45:00Z", "2026-01-03T01:45:00Z");
        insertarMovimiento(cuenta, "RETIRO", "PENDIENTE", "30.00", "2026-01-03T00:00:00Z", null);
        insertarMovimiento(cuenta, "LIBERACION", "FALLIDO", "20.00", "2026-01-03T00:00:00Z", "2026-01-03T02:00:00Z");
        insertarMovimiento(cuenta, "RESERVA", "CANCELADO", "15.00", "2026-01-03T00:00:00Z", "2026-01-03T03:00:00Z");
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.movimientos.totalRegistros").value(6))
                .andExpect(jsonPath("$.movimientos.porEstado.COMPLETADO").value(3))
                .andExpect(jsonPath("$.movimientos.porEstado.PENDIENTE").value(1))
                .andExpect(jsonPath("$.movimientos.porEstado.FALLIDO").value(1))
                .andExpect(jsonPath("$.movimientos.porEstado.CANCELADO").value(1))
                .andExpect(jsonPath("$.movimientos.montoCompletado").value("0.00"))
                .andExpect(jsonPath("$.resumenPorDia[0].montoMovimientosCompletados").value("0.00"));
    }

    @Test
    void movimientoNoCompletadoUsaFechaDeCreacion() throws Exception {
        insertarMovimiento(cuenta, "LIBERACION", "FALLIDO", "20.00", "2026-01-31T23:00:00Z",
                "2026-02-02T00:00:00Z");
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.movimientos.totalRegistros").value(1))
                .andExpect(jsonPath("$.movimientos.montoCompletado").value("0.00"))
                .andExpect(jsonPath("$.movimientos.registros[0].fecha").value("2026-01-31T23:00:00Z"));
    }

    @Test
    void transaccionesSimuladasSeIncluyenSinComisionInventada() throws Exception {
        ordenConTransaccion(cuenta, inversionista, null, "COMPRA", 1, "2026-01-03T00:00:00Z", "10.00", true,
                null, null, null, null);
        ordenConTransaccion(cuenta, inversionista, comisionista, "COMPRA", 1, "2026-01-03T01:00:00Z", "20.00", false,
                "0.40", "0.24", "0.16", "2026-01-03T02:00:00Z");
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.transacciones.totalRegistros").value(2))
                .andExpect(jsonPath("$.transacciones.volumenBrutoReal").value("20.00"))
                .andExpect(jsonPath("$.transacciones.volumenBrutoSimulado").value("10.00"))
                .andExpect(jsonPath("$.transacciones.registros[0].comision").value("0.00"))
                .andExpect(jsonPath("$.transacciones.registros[0].simulada").value(true));
    }

    @Test
    void pnlRealizadoUsaCostoPromedioIncluyendoComision() throws Exception {
        ordenConTransaccion(cuenta, inversionista, comisionista, "COMPRA", 10, "2026-01-02T00:00:00Z", "100.00", false,
                "20.00", "12.00", "8.00", "2026-01-03T00:00:00Z");
        ordenConTransaccion(cuenta, inversionista, comisionista, "COMPRA", 10, "2026-01-04T00:00:00Z", "200.00", false,
                "40.00", "24.00", "16.00", "2026-01-05T00:00:00Z");
        ordenConTransaccion(cuenta, inversionista, comisionista, "VENTA", 10, "2026-01-10T00:00:00Z", "180.00", false,
                "36.00", "21.60", "14.40", "2026-02-02T00:00:00Z");
        ordenConTransaccion(cuenta, inversionista, comisionista, "VENTA", 1, "2026-02-01T00:00:00Z", "190.00", false,
                "3.80", "2.28", "1.52", "2026-02-02T00:00:00Z");
        String respuesta = reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.gananciaPerdidaRealizada.real").value("234.00"))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> dias = JsonPath.read(respuesta, "$.resumenPorDia");
        assertThat(dias).anySatisfy(dia -> {
            assertThat(dia.get("fecha")).isEqualTo("2026-01-10");
            assertThat(dia.get("gananciaPerdidaRealizadaReal")).isEqualTo("234.00");
        });
    }

    @Test
    void pnlVentasParcialesConservaPrecisionDelCostoPromedio() throws Exception {
        ordenConTransaccion(cuenta, inversionista, null, "COMPRA", 3, "2026-01-02T00:00:00Z", "0.3350", false,
                null, null, null, null);
        ordenConTransaccion(cuenta, inversionista, null, "VENTA", 1, "2026-01-04T00:00:00Z", "0.3500", false,
                null, null, null, null);
        ordenConTransaccion(cuenta, inversionista, null, "VENTA", 1, "2026-01-06T00:00:00Z", "0.3500", false,
                null, null, null, null);
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.gananciaPerdidaRealizada.real").value("0.04"));
    }

    @Test
    void pnlSeparaInventarioRealYSimuladoYConservaFeeHistorica() throws Exception {
        ordenConTransaccion(cuenta, inversionista, null, "COMPRA", 10, "2026-01-02T00:00:00Z", "100.00", true,
                null, null, null, null);
        ordenConTransaccion(cuenta, inversionista, comisionista, "COMPRA", 10, "2026-01-03T00:00:00Z", "200.00", false,
                "40.00", "24.00", "16.00", "2026-02-02T00:00:00Z");
        ordenConTransaccion(cuenta, inversionista, null, "VENTA", 5, "2026-01-04T00:00:00Z", "120.00", true,
                null, null, null, null);
        ordenConTransaccion(cuenta, inversionista, comisionista, "VENTA", 5, "2026-01-05T00:00:00Z", "220.00", false,
                "22.00", "13.20", "8.80", "2026-02-03T00:00:00Z");
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.gananciaPerdidaRealizada.real").value("58.00"))
                .andExpect(jsonPath("$.gananciaPerdidaRealizada.simulada").value("100.00"));
    }

    @Test
    void comisionistaSoloVeSusClientesYComisiones() throws Exception {
        ordenConTransaccion(cuenta, inversionista, comisionista, "COMPRA", 1, "2026-01-03T00:00:00Z", "10.00", false,
                "0.20", "0.12", "0.08", "2026-01-04T00:00:00Z");
        ordenConTransaccion(otraCuenta, otraInversionista, otroComisionista, "COMPRA", 1,
                "2026-01-03T00:00:00Z", "20.00", false, "0.40", "0.24", "0.16", "2026-01-04T00:00:00Z");
        reporteComisionista(comisionista, inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.comisiones.total").value("0.08"))
                .andExpect(jsonPath("$.comisiones.plataforma").value("0.00"))
                .andExpect(jsonPath("$.comisiones.comisionista").value("0.08"))
                .andExpect(jsonPath("$.transacciones.totalRegistros").value(1));
    }

    @Test
    void consultaPosteriorVeNuevosRegistros() throws Exception {
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordenes.totalRegistros").value(0));
        insertarOrden(cuenta, inversionista, null, "COMPRA", 1, fecha("2026-01-05T12:00:00Z"), "AFTER");
        reporteUsuario(inversionista, DESDE, HASTA).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordenes.totalRegistros").value(1));
    }

    @Test
    void clienteAjenoNoFiltraDatosNiDetallesInternos() throws Exception {
        var response = reporteComisionista(otroComisionista, inversionista, DESDE, HASTA)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("cuentaId", "SELECT", "asignacion_comisionista", "contrasena");
    }

    @Test
    void paginacionInvalidaSeRechaza() throws Exception {
        mvc.perform(reporteUsuarioBuilder(inversionista, DESDE, HASTA).param("pagina", "-1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
        mvc.perform(reporteUsuarioBuilder(inversionista, DESDE, HASTA).param("tamano", "0"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
        mvc.perform(reporteUsuarioBuilder(inversionista, DESDE, HASTA).param("tamano", "201"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder reporteUsuarioBuilder(
            UUID userId, Instant desde, Instant hasta) {
        return get("/api/v1/reportes/usuario").with(user(userId.toString()).roles("INVERSIONISTA"))
                .param("desde", desde.toString()).param("hasta", hasta.toString());
    }

    private org.springframework.test.web.servlet.ResultActions reporteUsuario(UUID userId, Instant desde, Instant hasta)
            throws Exception { return mvc.perform(reporteUsuarioBuilder(userId, desde, hasta)); }

    private org.springframework.test.web.servlet.ResultActions reporteComisionista(UUID userId, UUID cliente,
            Instant desde, Instant hasta) throws Exception {
        return mvc.perform(get("/api/v1/reportes/comisionista").with(user(userId.toString()).roles("COMISIONISTA"))
                .param("clienteId", cliente.toString()).param("desde", desde.toString()).param("hasta", hasta.toString()));
    }

    private UUID crearInversionista(String nombre) {
        UUID id = crearUsuario(nombre, 1);
        jdbc.update("INSERT INTO inversionista (usuario_id,nivel_experiencia_id) VALUES (?,1)", id);
        return id;
    }

    private UUID crearComisionista(String nombre) {
        UUID id = crearUsuario(nombre, 2);
        jdbc.update("""
                INSERT INTO comisionista (usuario_id,numero_licencia,entidad_certificadora,certificado_desde,activo)
                VALUES (?,?,'AMV',?,TRUE)
                """, id, "LIC-" + id, LocalDate.now().minusDays(10));
        return id;
    }

    private UUID crearUsuario(String nombre, int rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario(id,rol_id,estado_usuario_id,nombre,apellido,correo,contrasena_hash)
                VALUES (?, ?, 1, ?, 'Test', ?, 'hash')
                """, id, rol, nombre, nombre + "-" + id + "@example.test");
        return id;
    }

    private UUID crearCuenta(UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO cuenta_corretaje(id,inversionista_id) VALUES (?,?)", id, userId);
        return id;
    }

    private void asociar(UUID com, UUID inv, boolean vigente) {
        jdbc.update("""
                INSERT INTO asignacion_comisionista(id,inversionista_id,comisionista_id,asignada_en,finalizada_en)
                VALUES (?,?,?, ?, ?)
                """, UUID.randomUUID(), inv, com, Timestamp.from(DESDE.minusSeconds(60)),
                vigente ? null : Timestamp.from(DESDE));
    }

    private UUID insertarOrden(UUID cuentaId, UUID actorId, UUID comId, String lado, int cantidad,
                               Instant creada, String clave) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO orden (id,cuenta_id,accion_id,tipo_orden_id,estado_orden_id,creada_por_id,lado,cantidad,
                                   clave_idempotencia,trace_id,creada_en,comisionista_id)
                VALUES (?, ?, (SELECT id FROM accion WHERE ticker='AAPL'), 1, 1, ?, ?, ?, ?, ?, ?, ?)
                """, id, cuentaId, actorId, lado, cantidad, clave, "trace-" + id, Timestamp.from(creada), comId);
        return id;
    }

    private UUID ordenConTransaccion(UUID cuentaId, UUID actorId, UUID comId, String lado, int cantidad,
            String ejecutada, String precio, boolean simulada, String total, String plataforma, String parteCom,
            String liquidada) {
        Instant fecha = fecha(ejecutada);
        UUID orden = insertarOrden(cuentaId, actorId, comId, lado, cantidad, fecha, "ORD-" + UUID.randomUUID());
        UUID trans = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transaccion(id,orden_id,cantidad_ejecutada,precio_ejecucion,ejecutada_en,simulada,trace_id)
                VALUES (?,?,?,?,?,?,?)
                """, trans, orden, cantidad, new BigDecimal(precio), Timestamp.from(fecha), simulada, "trace-" + trans);
        if (total != null) {
            jdbc.update("""
                    INSERT INTO comision(transaccion_id,orden_id,porcentaje,monto_total,monto_plataforma,
                                         monto_comisionista,comisionista_id,liquidada_en,trace_id)
                    VALUES (?,?,2.00,?,?,?,?,?,?)
                    """, trans, orden, new BigDecimal(total), new BigDecimal(plataforma), new BigDecimal(parteCom),
                    comId, Timestamp.from(fecha(liquidada)), "trace-" + trans);
        }
        return orden;
    }

    private void insertarMovimiento(UUID cuentaId, String tipo, String estado, String monto, String creado,
                                    String completado) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO movimiento_fondos(id,cuenta_id,tipo,estado,monto,moneda,clave_idempotencia,
                                              trace_id,creado_en,completado_en)
                VALUES (?,?,?,?,?,'USD',?,?,?,?)
                """, id, cuentaId, tipo, estado, new BigDecimal(monto), "MOV-" + id, "trace-" + id,
                Timestamp.from(fecha(creado)), completado == null ? null : Timestamp.from(fecha(completado)));
    }

    private static Instant fecha(String value) { return Instant.parse(value); }
}
