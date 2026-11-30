package co.edu.udistrital.accionesud.comisionistas.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.comisionistas.application.service.ComisionistasService;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Asociacion;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.out.persistence.AccesoComisionistaJdbcAdapter;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.out.persistence.ComisionistasJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.LocalDate;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** SCRUM-52 de punta a punta: HTTP, roles, persistencia, auditoría y rollback sobre Postgres. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ComisionistasPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired AccesoComisionistaPort acceso;
    @Autowired TransaccionPort transaccion;
    @Autowired RegistradorAuditoria registrador;
    @Autowired PublicadorEventosPort publicador;

    private UUID carlos;
    private UUID andrea;
    private UUID laura;

    @BeforeEach
    void preparar() {
        carlos = crearComisionista("Carlos", true, LocalDate.now().minusYears(1), null);
        andrea = crearComisionista("Andrea", true, LocalDate.now().minusYears(1), LocalDate.now().plusYears(1));
        laura = crearInversionista("Laura");
    }

    // ------------------------------------------------------------------ datos

    private UUID crearUsuario(String nombre, int rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, ?, 1, ?, 'Prueba', ?, 'hash')""", id, rol, nombre, nombre + "-" + id + "@example.test");
        return id;
    }

    private UUID crearInversionista(String nombre) {
        UUID id = crearUsuario(nombre, 1);
        jdbc.update("""
                INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo)
                VALUES (?, 1, 'MEDIO')""", id);
        return id;
    }

    private UUID crearComisionista(String nombre, boolean activo, LocalDate desde, LocalDate hasta) {
        UUID id = crearUsuario(nombre, 2);
        jdbc.update("""
                INSERT INTO comisionista (usuario_id, numero_licencia, entidad_certificadora, certificado_desde,
                                          certificado_hasta, activo)
                VALUES (?, ?, 'AMV', ?, ?, ?)""", id, "LIC-" + id, desde, hasta, activo);
        return id;
    }

    private static RequestPostProcessor inversionista(UUID id) {
        return user(id.toString()).roles("INVERSIONISTA");
    }

    private static RequestPostProcessor comisionista(UUID id) {
        return user(id.toString()).roles("COMISIONISTA");
    }

    private ResultActions asociar(UUID inversionista, UUID comisionista) throws Exception {
        return mockMvc.perform(put("/api/v1/perfil/comisionista").with(inversionista(inversionista))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"comisionistaId\":\"" + comisionista + "\"}"));
    }

    private List<String> auditoriaDe(UUID inversionista) {
        return jdbc.queryForList("""
                SELECT accion FROM auditoria_evento
                WHERE entidad = 'ASIGNACION_COMISIONISTA' AND detalle ->> 'inversionistaId' = ?
                ORDER BY id""", String.class, inversionista.toString());
    }

    private int asociacionesVigentes(UUID inversionista) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM asignacion_comisionista
                WHERE inversionista_id = ? AND finalizada_en IS NULL""", Integer.class, inversionista);
    }

    // ------------------------------------------------------------------ asociación

    @Test
    void elPuertoDeAccesoUsaLasAsociacionesPersistidas() {
        assertThat(acceso).isInstanceOf(AccesoComisionistaJdbcAdapter.class);
    }

    @Test
    void listaSoloComisionistasHabilitados() throws Exception {
        UUID inactivo = crearComisionista("Inactivo", false, LocalDate.now().minusYears(1), null);
        UUID vencido = crearComisionista("Vencido", true, LocalDate.now().minusYears(2), LocalDate.now().minusDays(1));

        String cuerpo = mockMvc.perform(get("/api/v1/comisionistas").with(inversionista(laura)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<String> ids = JsonPath.read(cuerpo, "$[*].id");
        assertThat(ids).contains(carlos.toString(), andrea.toString())
                .doesNotContain(inactivo.toString(), vencido.toString());
    }

    @Test
    void asignaCambiaYFinalizaConAuditoriaYAccesoCoherente() throws Exception {
        mockMvc.perform(get("/api/v1/perfil/comisionista").with(inversionista(laura)))
                .andExpect(status().isNoContent());

        asociar(laura, carlos).andExpect(status().isOk())
                .andExpect(jsonPath("$.comisionista.id").value(carlos.toString()))
                .andExpect(jsonPath("$.comisionista.nombre").value("Carlos Prueba"));
        assertThat(acceso.puedeAcceder(carlos, laura)).isTrue();
        assertThat(acceso.comisionistaVigenteDe(laura)).contains(carlos);

        asociar(laura, andrea).andExpect(status().isOk())
                .andExpect(jsonPath("$.comisionista.id").value(andrea.toString()));
        assertThat(acceso.puedeAcceder(carlos, laura)).isFalse();
        assertThat(acceso.puedeAcceder(andrea, laura)).isTrue();
        assertThat(asociacionesVigentes(laura)).isEqualTo(1);
        mockMvc.perform(get("/api/v1/clientes/" + laura).with(comisionista(carlos)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("CLIENTE_NO_ENCONTRADO"));
        mockMvc.perform(get("/api/v1/clientes/" + laura).with(comisionista(andrea)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombre").value("Laura Prueba"))
                .andExpect(jsonPath("$.nivelRiesgo").value("MEDIO"));

        mockMvc.perform(delete("/api/v1/perfil/comisionista").with(inversionista(laura)))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/v1/perfil/comisionista").with(inversionista(laura)))
                .andExpect(status().isNoContent());
        assertThat(acceso.puedeAcceder(andrea, laura)).isFalse();
        assertThat(acceso.comisionistaVigenteDe(laura)).isEmpty();
        assertThat(asociacionesVigentes(laura)).isZero();

        assertThat(auditoriaDe(laura)).containsExactly(
                "ASOCIACION_COMISIONISTA_ASIGNADA",
                "ASOCIACION_COMISIONISTA_FINALIZADA", "ASOCIACION_COMISIONISTA_ASIGNADA",
                "ASOCIACION_COMISIONISTA_FINALIZADA");
        Integer conTrace = jdbc.queryForObject("""
                SELECT count(*) FROM auditoria_evento
                WHERE entidad = 'ASIGNACION_COMISIONISTA' AND detalle ->> 'inversionistaId' = ?
                  AND actor_id = ? AND trace_id <> ''""", Integer.class, laura.toString(), laura);
        assertThat(conTrace).isEqualTo(4);
    }

    @Test
    void rechazaComisionistasNoHabilitadosOInexistentes() throws Exception {
        UUID inactivo = crearComisionista("Inactivo", false, LocalDate.now().minusYears(1), null);
        UUID vencido = crearComisionista("Vencido", true, LocalDate.now().minusYears(2), LocalDate.now().minusDays(1));
        UUID usuarioSuspendido = crearComisionista("Suspendido", true, LocalDate.now().minusYears(1), null);
        jdbc.update("UPDATE usuario SET estado_usuario_id = 3 WHERE id = ?", usuarioSuspendido);

        for (UUID noHabilitado : List.of(inactivo, vencido, usuarioSuspendido)) {
            asociar(laura, noHabilitado).andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.codigo").value("COMISIONISTA_NO_HABILITADO"));
        }
        asociar(laura, UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("COMISIONISTA_NO_ENCONTRADO"));
        mockMvc.perform(put("/api/v1/perfil/comisionista").with(inversionista(laura))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(asociacionesVigentes(laura)).isZero();
        assertThat(auditoriaDe(laura)).isEmpty();
    }

    @Test
    void siUnComisionistaPierdeLaCertificacionYaNoAccedeAlCliente() throws Exception {
        asociar(laura, carlos).andExpect(status().isOk());

        jdbc.update("UPDATE comisionista SET activo = FALSE WHERE usuario_id = ?", carlos);

        assertThat(acceso.puedeAcceder(carlos, laura)).isFalse();
        assertThat(acceso.comisionistaVigenteDe(laura)).contains(carlos);
    }

    @Test
    void cadaRolSoloUsaSusEndpoints() throws Exception {
        mockMvc.perform(put("/api/v1/perfil/comisionista").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comisionistaId\":\"" + andrea + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/clientes").with(inversionista(laura))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/estrategias").with(inversionista(laura))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/comisionistas").with(user(UUID.randomUUID().toString()).roles("ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/clientes")).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ clientes y estrategias

    @Test
    void listaSoloLosClientesVigentesDelComisionista() throws Exception {
        UUID mateo = crearInversionista("Mateo");
        UUID valentina = crearInversionista("Valentina");
        asociar(laura, carlos).andExpect(status().isOk());
        asociar(mateo, carlos).andExpect(status().isOk());
        asociar(valentina, andrea).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/clientes").param("tamano", "1").with(comisionista(carlos)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElementos").value(2))
                .andExpect(jsonPath("$.totalPaginas").value(2))
                .andExpect(jsonPath("$.contenido.length()").value(1))
                .andExpect(jsonPath("$.contenido[0].nombre").value("Laura Prueba"));
        mockMvc.perform(get("/api/v1/clientes/" + valentina).with(comisionista(carlos)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/clientes").param("tamano", "500").with(comisionista(carlos)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void gestionaEstrategiasDeSusClientes() throws Exception {
        UUID valentina = crearInversionista("Valentina");
        asociar(laura, carlos).andExpect(status().isOk());
        asociar(valentina, andrea).andExpect(status().isOk());
        String nueva = "{\"clienteId\":\"" + laura + "\",\"nombre\":\"Crecimiento\",\"descripcion\":\"Tecnología\"}";

        String cuerpo = mockMvc.perform(post("/api/v1/estrategias").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content(nueva))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.estado").value("ACTIVA"))
                .andExpect(jsonPath("$.clienteId").value(laura.toString()))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(cuerpo, "$.id");

        mockMvc.perform(post("/api/v1/estrategias").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content(nueva))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("ESTRATEGIA_DUPLICADA"));
        mockMvc.perform(post("/api/v1/estrategias").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clienteId\":\"" + valentina + "\",\"nombre\":\"Ajena\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("CLIENTE_NO_ENCONTRADO"));

        mockMvc.perform(patch("/api/v1/estrategias/" + id).with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"ARCHIVADA\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("ARCHIVADA"))
                .andExpect(jsonPath("$.descripcion").value("Tecnología"));
        mockMvc.perform(get("/api/v1/estrategias").param("estado", "ARCHIVADA").with(comisionista(carlos)))
                .andExpect(jsonPath("$.totalElementos").value(1));
        mockMvc.perform(patch("/api/v1/estrategias/" + id).with(comisionista(andrea))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"nombre\":\"Robada\"}"))
                .andExpect(status().isNotFound());

        asociar(laura, andrea).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/estrategias").with(comisionista(carlos)))
                .andExpect(jsonPath("$.totalElementos").value(0));

        assertThat(jdbc.queryForList("""
                SELECT accion FROM auditoria_evento WHERE entidad = 'ESTRATEGIA_CLIENTE' AND entidad_id = ?
                ORDER BY id""", String.class, id))
                .containsExactly("ESTRATEGIA_CREADA", "ESTRATEGIA_ACTUALIZADA");
    }

    @Test
    void unComisionistaNoHabilitadoNoVeNiModificaClientesNiEstrategias() throws Exception {
        asociar(laura, carlos).andExpect(status().isOk());
        String cuerpo = mockMvc.perform(post("/api/v1/estrategias").with(comisionista(carlos))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clienteId\":\"" + laura + "\",\"nombre\":\"Ingresos\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String estrategia = JsonPath.read(cuerpo, "$.id");

        // Primero se desactiva; luego se reactiva y se vence la certificación.
        for (String cambio : List.of(
                "UPDATE comisionista SET activo = FALSE WHERE usuario_id = ?",
                "UPDATE comisionista SET activo = TRUE, certificado_hasta = current_date - 1 WHERE usuario_id = ?")) {
            jdbc.update(cambio, carlos);

            mockMvc.perform(get("/api/v1/clientes").with(comisionista(carlos)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.codigo").value("ACCESO_DENEGADO"));
            mockMvc.perform(get("/api/v1/clientes/" + laura).with(comisionista(carlos)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/estrategias").with(comisionista(carlos)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/estrategias").with(comisionista(carlos))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"clienteId\":\"" + laura + "\",\"nombre\":\"Otra\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(patch("/api/v1/estrategias/" + estrategia).with(comisionista(carlos))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"nombre\":\"Cambio\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM estrategia_cliente WHERE id = ? AND nombre = 'Ingresos'",
                Integer.class, UUID.fromString(estrategia))).isEqualTo(1);
    }

    @Test
    void repetirLaAsociacionVigenteConLaCertificacionVencidaNoCambiaNada() throws Exception {
        asociar(laura, carlos).andExpect(status().isOk());
        jdbc.update("UPDATE comisionista SET certificado_hasta = current_date - 1 WHERE usuario_id = ?", carlos);

        asociar(laura, carlos).andExpect(status().isOk())
                .andExpect(jsonPath("$.comisionista.id").value(carlos.toString()));

        assertThat(asociacionesVigentes(laura)).isEqualTo(1);
        assertThat(auditoriaDe(laura)).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA");
        // Cambiar a otro comisionista vencido sí se rechaza.
        jdbc.update("UPDATE comisionista SET certificado_hasta = current_date - 1 WHERE usuario_id = ?", andrea);
        asociar(laura, andrea).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.codigo").value("COMISIONISTA_NO_HABILITADO"));
    }

    @Test
    void dosAsociacionesSimultaneasDejanUnaSolaRelacionVigenteYAuditoriaCoherente() throws Exception {
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        CountDownLatch salida = new CountDownLatch(1);
        try {
            List<Future<Integer>> resultados = new ArrayList<>();
            for (UUID comisionista : List.of(carlos, andrea)) {
                resultados.add(hilos.submit(() -> {
                    salida.await();
                    return asociar(laura, comisionista).andReturn().getResponse().getStatus();
                }));
            }
            salida.countDown();
            for (Future<Integer> resultado : resultados) {
                assertThat(resultado.get()).isEqualTo(200);
            }
        } finally {
            hilos.shutdownNow();
        }

        assertThat(asociacionesVigentes(laura)).isEqualTo(1);
        Integer total = jdbc.queryForObject("SELECT count(*) FROM asignacion_comisionista WHERE inversionista_id = ?",
                Integer.class, laura);
        Integer finalizadas = jdbc.queryForObject("""
                SELECT count(*) FROM asignacion_comisionista WHERE inversionista_id = ? AND finalizada_en IS NOT NULL""",
                Integer.class, laura);
        // Una se asignó y la otra la reemplazó: 2 asignaciones, 1 finalizada, y la auditoría las refleja igual.
        assertThat(total).isEqualTo(2);
        assertThat(finalizadas).isEqualTo(1);
        assertThat(auditoriaDe(laura)).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA",
                "ASOCIACION_COMISIONISTA_FINALIZADA", "ASOCIACION_COMISIONISTA_ASIGNADA");
    }

    // ------------------------------------------------------------------ atomicidad

    @Test
    void siFallaLaNuevaAsociacionSeConservaLaAnteriorYNoQuedaAuditoria() throws Exception {
        asociar(laura, carlos).andExpect(status().isOk());
        ComisionistasJdbcAdapter fallaAlGuardar = new ComisionistasJdbcAdapter(jdbc) {
            @Override
            public void guardarAsociacion(Asociacion asociacion) {
                throw new IllegalStateException("falla simulada");
            }
        };
        ComisionistasService servicio = new ComisionistasService(fallaAlGuardar, transaccion, registrador,
                publicador, Clock.systemUTC());

        assertThatThrownBy(() -> servicio.asociar(laura, andrea)).hasMessage("falla simulada");

        assertThat(acceso.comisionistaVigenteDe(laura)).contains(carlos);
        assertThat(acceso.puedeAcceder(carlos, laura)).isTrue();
        assertThat(auditoriaDe(laura)).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA");
    }
}
