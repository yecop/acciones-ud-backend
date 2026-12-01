package co.edu.udistrital.accionesud.propuestas.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.propuestas.application.port.in.VencerPropuestasUseCase;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** SCRUM-53 de punta a punta: HTTP, roles, órdenes reales, historial, auditoría y vencimiento sobre Postgres. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class PropuestasPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.propuestas.vencimiento.habilitado", () -> "false");
        // Sin el saldo inicial simulado, el saldo de la cuenta es exactamente el que fija la prueba.
        registry.add("accionesud.saldo-inicial-simulado", () -> "0");
    }

    @Autowired MockMvc mockMvc;
    @Autowired VencerPropuestasUseCase vencimiento;
    @MockBean PrecioSimulacionPort precios;

    private UUID carlos;
    private UUID laura;
    private UUID pedro;

    @BeforeEach
    void preparar() throws Exception {
        when(precios.obtener(anyString(), anyBoolean())).thenAnswer(inv -> new PrecioSimulacion(
                inv.getArgument(0), "NASDAQ", new BigDecimal("100.00"), Instant.now(), false, null, null, true,
                null));
        carlos = crearComisionista("Carlos");
        laura = crearInversionista("Laura", new BigDecimal("10000.00"));
        pedro = crearInversionista("Pedro", new BigDecimal("10000.00"));
        mockMvc.perform(put("/api/v1/perfil/comisionista").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comisionistaId\":\"" + carlos + "\"}"))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ datos

    private UUID crearUsuario(String nombre, int rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, ?, 1, ?, 'Prueba', ?, 'hash')""", id, rol, nombre, nombre + "-" + id + "@example.test");
        return id;
    }

    private UUID crearInversionista(String nombre, BigDecimal saldo) {
        UUID id = crearUsuario(nombre, 1);
        jdbc.update("""
                INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo)
                VALUES (?, 1, 'MEDIO')""", id);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id, saldo_disponible) VALUES (?, ?, ?)",
                UUID.randomUUID(), id, saldo);
        return id;
    }

    private UUID crearComisionista(String nombre) {
        UUID id = crearUsuario(nombre, 2);
        jdbc.update("""
                INSERT INTO comisionista (usuario_id, numero_licencia, entidad_certificadora, certificado_desde,
                                          certificado_hasta, activo)
                VALUES (?, ?, 'AMV', ?, NULL, TRUE)""", id, "LIC-" + id, LocalDate.now().minusYears(1));
        return id;
    }

    private static RequestPostProcessor inversionista(UUID id) {
        return user(id.toString()).roles("INVERSIONISTA");
    }

    private static RequestPostProcessor comisionista(UUID id) {
        return user(id.toString()).roles("COMISIONISTA");
    }

    private static String cuerpo(UUID cliente, int cantidad) {
        return """
                {"clienteId":"%s","titulo":"Compra de Apple","nota":"Aprovechar la caída",
                 "ordenes":[{"ticker":"aapl","lado":"COMPRA","tipo":"MARKET","cantidad":%d},
                            {"ticker":"MSFT","lado":"COMPRA","tipo":"LIMIT","cantidad":1,"precioLimite":95.5}],
                 "venceEn":"%s"}""".formatted(cliente, cantidad, Instant.now().plus(2, ChronoUnit.DAYS));
    }

    private UUID crearPropuesta(int cantidad) throws Exception {
        String respuesta = mockMvc.perform(post("/api/v1/propuestas").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content(cuerpo(laura, cantidad)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(respuesta, "$.id"));
    }

    private ResultActions accion(UUID propuesta, String accion, RequestPostProcessor quien) throws Exception {
        return mockMvc.perform(post("/api/v1/propuestas/" + propuesta + "/" + accion).with(quien));
    }

    private int ordenesDe(UUID inversionista) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM orden o JOIN cuenta_corretaje c ON c.id = o.cuenta_id
                WHERE c.inversionista_id = ?""", Integer.class, inversionista);
    }

    private List<String> auditoriaDe(UUID propuesta) {
        return jdbc.queryForList("""
                SELECT accion FROM auditoria_evento WHERE entidad = 'PROPUESTA_ORDEN' AND entidad_id = ?
                ORDER BY id""", String.class, propuesta.toString());
    }

    private String estadoGuardado(UUID propuesta) {
        return jdbc.queryForObject("SELECT estado FROM propuesta_orden WHERE id = ?", String.class, propuesta);
    }

    // ------------------------------------------------------------------ flujo

    @Test
    void creaApruebaYFirmaCreandoLasOrdenesDelClienteUnaSolaVez() throws Exception {
        UUID id = crearPropuesta(2);

        mockMvc.perform(get("/api/v1/propuestas").with(inversionista(laura)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contenido[0].id").value(id.toString()))
                .andExpect(jsonPath("$.contenido[0].estado").value("PENDIENTE_APROBACION"))
                .andExpect(jsonPath("$.contenido[0].comisionistaNombre").value("Carlos Prueba"))
                .andExpect(jsonPath("$.contenido[0].ordenes[0].ticker").value("AAPL"))
                .andExpect(jsonPath("$.contenido[0].historial").doesNotExist());
        accion(id, "aprobar", inversionista(laura)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("APROBADA"));

        accion(id, "firmar", comisionista(carlos)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("FIRMADA"))
                .andExpect(jsonPath("$.ordenesIds.length()").value(2))
                .andExpect(jsonPath("$.historial.length()").value(3))
                .andExpect(jsonPath("$.historial[2].actor.tipo").value("COMISIONISTA"));
        accion(id, "firmar", comisionista(carlos)).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordenesIds.length()").value(2));

        assertThat(ordenesDe(laura)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM orden o JOIN propuesta_orden_item i ON i.creada_orden_id = o.id
                WHERE i.propuesta_id = ? AND o.comisionista_id = ? AND o.creada_por_id = ?""",
                Integer.class, id, carlos, carlos)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT firmada_en IS NOT NULL FROM propuesta_orden WHERE id = ?",
                Boolean.class, id)).isTrue();
        assertThat(auditoriaDe(id)).containsExactly("PROPUESTA_CREADA", "PROPUESTA_APROBADA", "PROPUESTA_FIRMADA");
    }

    @Test
    void dosFirmasALaVezCreanLasOrdenesUnaSolaVez() throws Exception {
        UUID id = crearPropuesta(1);
        accion(id, "aprobar", inversionista(laura)).andExpect(status().isOk());

        ExecutorService hilos = Executors.newFixedThreadPool(2);
        CountDownLatch salida = new CountDownLatch(1);
        try {
            List<Future<Integer>> firmas = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                firmas.add(hilos.submit(() -> {
                    salida.await();
                    return accion(id, "firmar", comisionista(carlos)).andReturn().getResponse().getStatus();
                }));
            }
            salida.countDown();
            for (Future<Integer> firma : firmas) {
                assertThat(firma.get()).isEqualTo(200);
            }
        } finally {
            hilos.shutdownNow();
        }

        assertThat(ordenesDe(laura)).isEqualTo(2);
        assertThat(auditoriaDe(id)).containsOnlyOnce("PROPUESTA_FIRMADA");
    }

    @Test
    void siUnaOrdenFallaAlFirmarNoSeCreaNingunaYLaPropuestaSigueAprobada() throws Exception {
        UUID id = crearPropuesta(1);
        accion(id, "aprobar", inversionista(laura)).andExpect(status().isOk());
        // Alcanza para la primera orden (1 AAPL ≈ 102) pero no para la segunda (1 MSFT ≈ 97): la primera
        // se reserva y después se revierte.
        jdbc.update("UPDATE cuenta_corretaje SET saldo_disponible = 150.00 WHERE inversionista_id = ?", laura);

        accion(id, "firmar", comisionista(carlos)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.codigo").value("FONDOS_INSUFICIENTES"));

        assertThat(estadoGuardado(id)).isEqualTo("APROBADA");
        assertThat(ordenesDe(laura)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM propuesta_orden_item WHERE propuesta_id = ? AND creada_orden_id IS NOT NULL""",
                Integer.class, id)).isZero();
        assertThat(auditoriaDe(id)).containsExactly("PROPUESTA_CREADA", "PROPUESTA_APROBADA");
        assertThat(jdbc.queryForObject("SELECT saldo_disponible FROM cuenta_corretaje WHERE inversionista_id = ?",
                BigDecimal.class, laura)).isEqualByComparingTo("150.00");
    }

    // ------------------------------------------------------------------ autorización

    @Test
    void soloElClienteApruebaYSoloElComisionistaCreaYFirma() throws Exception {
        UUID id = crearPropuesta(1);

        mockMvc.perform(get("/api/v1/propuestas/" + id).with(inversionista(pedro)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.codigo").value("PROPUESTA_NO_ENCONTRADA"));
        accion(id, "aprobar", inversionista(pedro)).andExpect(status().isNotFound());
        accion(id, "aprobar", comisionista(carlos)).andExpect(status().isForbidden());
        accion(id, "firmar", inversionista(laura)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/propuestas").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content(cuerpo(laura, 1)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/propuestas").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content(cuerpo(pedro, 1)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.codigo").value("CLIENTE_NO_ENCONTRADO"));
        mockMvc.perform(get("/api/v1/propuestas").with(inversionista(pedro)))
                .andExpect(jsonPath("$.totalElementos").value(0));

        assertThat(estadoGuardado(id)).isEqualTo("PENDIENTE_APROBACION");
    }

    @Test
    void validaLaPropuestaYRechazarExigeMotivo() throws Exception {
        mockMvc.perform(post("/api/v1/propuestas").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"clienteId":"%s","titulo":"x","ordenes":[{"ticker":"AAPL","lado":"COMPRA",
                                 "tipo":"STOP_LOSS","cantidad":1}],"venceEn":"2020-01-01T00:00:00Z"}"""
                                .formatted(laura)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"))
                .andExpect(jsonPath("$.detalles.length()").value(3));

        UUID id = crearPropuesta(1);
        mockMvc.perform(post("/api/v1/propuestas/" + id + "/rechazar").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"motivo\":\"\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/propuestas/" + id + "/rechazar").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"motivo\":\"Prefiero esperar\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("RECHAZADA"))
                .andExpect(jsonPath("$.motivoRechazo").value("Prefiero esperar"));
        accion(id, "aprobar", inversionista(laura)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("TRANSICION_INVALIDA"));
    }

    // ------------------------------------------------------------------ vencimiento

    @Test
    void unaPropuestaVencidaNoSeApruebaYElJobLaMarca() throws Exception {
        UUID alAprobar = crearPropuesta(1);
        UUID porJob = crearPropuesta(1);
        jdbc.update("""
                UPDATE propuesta_orden SET creada_en = now() - interval '3 days', vence_en = now() - interval '1 day'
                WHERE id IN (?, ?)""", alAprobar, porJob);

        mockMvc.perform(get("/api/v1/propuestas?estado=VENCIDA").with(comisionista(carlos)))
                .andExpect(jsonPath("$.totalElementos").value(2));
        accion(alAprobar, "aprobar", inversionista(laura)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("PROPUESTA_VENCIDA"));
        assertThat(estadoGuardado(alAprobar)).isEqualTo("VENCIDA");

        assertThat(vencimiento.vencer(100)).isGreaterThanOrEqualTo(1);
        assertThat(estadoGuardado(porJob)).isEqualTo("VENCIDA");
        mockMvc.perform(get("/api/v1/propuestas/" + porJob).with(inversionista(laura)))
                .andExpect(jsonPath("$.historial[1].actor.tipo").value("SISTEMA"));
        assertThat(auditoriaDe(porJob)).containsExactly("PROPUESTA_CREADA", "PROPUESTA_VENCIDA");
        assertThat(vencimiento.vencer(100)).isZero();
    }

    @Test
    void alTerminarLaRelacionElComisionistaDejaDeVerLas() throws Exception {
        UUID id = crearPropuesta(1);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/perfil/comisionista").with(inversionista(laura))).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/propuestas/" + id).with(comisionista(carlos)))
                .andExpect(status().isNotFound());
        accion(id, "aprobar", inversionista(laura)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("TRANSICION_INVALIDA"));
        mockMvc.perform(get("/api/v1/propuestas/" + id).with(inversionista(laura)))
                .andExpect(status().isOk());
    }
}
