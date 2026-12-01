package co.edu.udistrital.accionesud.mercado.infrastructure;

import co.edu.udistrital.accionesud.auth.infrastructure.config.AuthProperties;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ConfiguracionMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.MercadoCatalogoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.catalogo.MercadoCatalogoJdbcAdapter;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SCRUM-47 contra PostgreSQL real: la BD es la fuente de verdad y cada cambio admin se ve en la
 * siguiente consulta. Se omite sin Docker en local; el guard del CI exige que se ejecute.
 *
 * <p>Las semillas que se modifican se restauran en {@code @AfterEach}; la auditoría es
 * inmutable, así que se verifica por un {@code trace_id} único por prueba.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ConfiguracionMercadoPostgresIntegrationTest extends PostgresSpringSupport {

    /** Lunes 2026-02-16, 16:00Z: NYSE (11:00) y LSE (16:00) están abiertos. */
    private static final Instant INSTANTE_FIJO = Instant.parse("2026-02-16T16:00:00Z");
    private static final String BASE = "/api/v1/admin/mercados";
    private static final LocalDate FERIADO_NUEVO = LocalDate.of(2026, 2, 16);

    @TestConfiguration
    static class RelojFijoConfig {
        @Bean
        @Primary
        RelojPort relojFijo() {
            return () -> INSTANTE_FIJO;
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.actualizador-habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.cache.tipo", () -> "memoria");
        registry.add("management.health.redis.enabled", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired MercadoCatalogoPort catalogo;
    @Autowired ConfiguracionMercadoRepositoryPort repositorio;
    @Autowired JwtEncoder jwtEncoder;
    @Autowired AuthProperties authProperties;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<UUID> restriccionesCreadas = new ArrayList<>();
    private final List<String> mercadosConFeriado = new ArrayList<>();
    private Map<String, Object> horarioNyseOriginal;
    private UUID actor;
    private String trace;

    @BeforeEach
    void capturarSemillas() {
        horarioNyseOriginal = jdbc.queryForMap(
                "SELECT zona_horaria, hora_apertura, hora_cierre FROM mercado WHERE codigo = 'NYSE'");
        restriccionesCreadas.clear();
        mercadosConFeriado.clear();
        actor = UUID.randomUUID();
        trace = UUID.randomUUID().toString();
    }

    @AfterEach
    void restaurarSemillas() {
        jdbc.update("UPDATE mercado SET zona_horaria = ?, hora_apertura = ?, hora_cierre = ? "
                        + "WHERE codigo = 'NYSE'",
                horarioNyseOriginal.get("zona_horaria"),
                horarioNyseOriginal.get("hora_apertura"),
                horarioNyseOriginal.get("hora_cierre"));
        for (String codigo : mercadosConFeriado) {
            jdbc.update("DELETE FROM feriado_mercado WHERE mercado_id = "
                            + "(SELECT id FROM mercado WHERE codigo = ?) AND fecha = ?",
                    codigo, java.sql.Date.valueOf(FERIADO_NUEVO));
        }
        for (UUID id : restriccionesCreadas) {
            jdbc.update("DELETE FROM restriccion_mercado WHERE id = ?", id);
        }
    }

    @Test
    void configuracionMercadoUsaAdaptadorJdbc() {
        assertThat(catalogo).isInstanceOf(MercadoCatalogoJdbcAdapter.class);
        assertThat(repositorio).isInstanceOf(MercadoCatalogoJdbcAdapter.class);
    }

    @Test
    void catalogoJdbcLeeHorariosFeriadosYRestricciones() throws Exception {
        assertThat(jdbc.queryForObject("SELECT zona_horaria FROM mercado WHERE codigo = 'NYSE'",
                String.class)).isEqualTo("America/New_York");

        cambiarHorario("NYSE", "Europe/London", "08:00", "16:30");
        darDeAltaFeriado("LSE", "Feriado de prueba SCRUM-47");
        String idRestriccion = darDeAltaRestriccion("NYSE", "Mantenimiento de prueba");

        Map<String, Object> horario = jdbc.queryForMap(
                "SELECT zona_horaria, hora_apertura, hora_cierre FROM mercado WHERE codigo = 'NYSE'");
        assertThat(horario).containsEntry("zona_horaria", "Europe/London");

        Map<String, Object> feriado = jdbc.queryForMap("""
                SELECT f.descripcion, f.fecha, m.codigo
                FROM feriado_mercado f JOIN mercado m ON m.id = f.mercado_id
                WHERE m.codigo = 'LSE' AND f.fecha = ?
                """, java.sql.Date.valueOf(FERIADO_NUEVO));
        assertThat(feriado).containsEntry("descripcion", "Feriado de prueba SCRUM-47");

        Map<String, Object> restriccion = jdbc.queryForMap("""
                SELECT r.id, r.motivo, r.activa, r.creada_por_id, r.termina_en, m.codigo
                FROM restriccion_mercado r JOIN mercado m ON m.id = r.mercado_id
                WHERE r.id = ?
                """, UUID.fromString(idRestriccion));
        assertThat(restriccion).containsEntry("motivo", "Mantenimiento de prueba")
                .containsEntry("activa", true)
                .containsEntry("creada_por_id", null)
                .containsEntry("codigo", "NYSE");

        var mercado = catalogo.buscarPorCodigo(CodigoMercado.NYSE).orElseThrow();
        assertThat(mercado.zonaHoraria().getId()).isEqualTo("Europe/London");
        assertThat(mercado.horario().apertura().toString()).isEqualTo("08:00");
        assertThat(mercado.restriccionesMercado()).extracting(r -> r.id().toString())
                .contains(idRestriccion);
        assertThat(catalogo.buscarPorCodigo(CodigoMercado.LSE).orElseThrow()
                .feriados().esFeriado(CodigoMercado.LSE, FERIADO_NUEVO)).isTrue();
    }

    @Test
    void cambioDeConfiguracionSeReflejaEnConsultasPosteriores() throws Exception {
        cambiarHorario("NYSE", "Europe/London", "08:00", "16:30");

        mockMvc.perform(get("/api/v1/mercados/NYSE/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zonaHoraria").value("Europe/London"));
        assertThat(jdbc.queryForObject("SELECT zona_horaria FROM mercado WHERE codigo = 'NYSE'",
                String.class)).isEqualTo("Europe/London");
    }

    @Test
    void auditoriaDeCambioDeHorarioSePersiste() throws Exception {
        cambiarHorario("NYSE", "Europe/London", "08:00", "16:30");

        Map<String, Object> evento = jdbc.queryForMap("""
                SELECT accion, entidad, actor_id, detalle::text AS detalle
                FROM auditoria_evento WHERE trace_id = ?
                """, trace);
        assertThat(evento).containsEntry("accion", "HORARIO_MERCADO_ACTUALIZADO")
                .containsEntry("entidad", "MERCADO")
                .containsEntry("actor_id", actor);
        assertThat((String) evento.get("detalle")).contains("Europe/London").contains("08:00");
    }

    @Test
    void horarioInvalidoNoSePersiste() throws Exception {
        String zonaAntes = jdbc.queryForObject(
                "SELECT zona_horaria FROM mercado WHERE codigo = 'NYSE'", String.class);

        mockMvc.perform(put(BASE + "/NYSE/horario")
                        .header("Authorization", "Bearer " + token())
                        .header("X-Trace-Id", trace)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zonaHoraria\":\"UTC\",\"horaApertura\":\"16:00\","
                                + "\"horaCierre\":\"09:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));

        assertThat(jdbc.queryForObject("SELECT zona_horaria FROM mercado WHERE codigo = 'NYSE'",
                String.class)).isEqualTo(zonaAntes);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM auditoria_evento WHERE trace_id = ?", Integer.class, trace))
                .isZero();
    }

    @Test
    void restriccionInvalidaNoSePersiste() throws Exception {
        Integer antes = jdbc.queryForObject("SELECT count(*) FROM restriccion_mercado", Integer.class);

        mockMvc.perform(post(BASE + "/NYSE/restricciones")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Inválida\",\"iniciaEn\":\"2026-02-16T17:00:00Z\","
                                + "\"terminaEn\":\"2026-02-16T15:00:00Z\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM restriccion_mercado", Integer.class))
                .isEqualTo(antes);
    }

    @Test
    void feriadoRepetidoNoSeDuplica() throws Exception {
        darDeAltaFeriado("LSE", "Feriado repetido");
        darDeAltaFeriado("LSE", "Feriado repetido");

        Integer filas = jdbc.queryForObject("""
                SELECT count(*) FROM feriado_mercado f JOIN mercado m ON m.id = f.mercado_id
                WHERE m.codigo = 'LSE' AND f.fecha = ?
                """, Integer.class, java.sql.Date.valueOf(FERIADO_NUEVO));
        assertThat(filas).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM auditoria_evento WHERE trace_id = ?", Integer.class, trace))
                .isEqualTo(2);
    }

    @Test
    void restriccionCreadaSeReflejaEnElEstado() throws Exception {
        String id = darDeAltaRestriccion("NYSE", "Mantenimiento");

        mockMvc.perform(get("/api/v1/mercados/NYSE/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abierto").value(false))
                .andExpect(jsonPath("$.restricciones[?(@.codigo == 'RESTRICCION_MERCADO')]").exists());

        mockMvc.perform(delete(BASE + "/NYSE/restricciones/" + id)
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operacion").value("RESTRICCION_BAJA"));

        assertThat(jdbc.queryForObject("SELECT activa FROM restriccion_mercado WHERE id = ?",
                Boolean.class, UUID.fromString(id))).isFalse();
        mockMvc.perform(get("/api/v1/mercados/NYSE/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restricciones[?(@.codigo == 'RESTRICCION_MERCADO')]")
                        .doesNotExist());
    }

    @Test
    void listadoRestriccionesIncluyeActivasEInactivasParaAdminYLegal() throws Exception {
        String activa = darDeAltaRestriccion("NYSE", "Restricción activa para listado");
        String inactiva = darDeAltaRestriccion("LSE", "Restricción inactiva para listado");
        mockMvc.perform(delete(BASE + "/LSE/restricciones/" + inactiva)
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());

        String respuestaLegal = mockMvc.perform(get("/api/v1/restricciones")
                        .header("Authorization", "Bearer " + token("LEGAL")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode restricciones = objectMapper.readTree(respuestaLegal);
        JsonNode activaJson = restriccionEn(restricciones, activa);
        JsonNode inactivaJson = restriccionEn(restricciones, inactiva);
        assertThat(activaJson.path("mercado").asText()).isEqualTo("NYSE");
        assertThat(activaJson.path("motivo").asText()).isEqualTo("Restricción activa para listado");
        assertThat(activaJson.path("activa").asBoolean()).isTrue();
        assertThat(inactivaJson.path("mercado").asText()).isEqualTo("LSE");
        assertThat(inactivaJson.path("activa").asBoolean()).isFalse();

        mockMvc.perform(get("/api/v1/restricciones")
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/restricciones")
                        .header("Authorization", "Bearer " + token("INVERSIONISTA")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("ACCESO_DENEGADO"));
    }

    @Test
    void bajaInexistenteDevuelve404YNoAudita() throws Exception {
        mockMvc.perform(delete(BASE + "/NYSE/restricciones/" + UUID.randomUUID())
                        .header("Authorization", "Bearer " + token())
                        .header("X-Trace-Id", trace))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("CONFIGURACION_MERCADO_NO_ENCONTRADO"));

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM auditoria_evento WHERE trace_id = ?", Integer.class, trace))
                .isZero();
    }

    @Test
    void feriadoCreadoSeReflejaEnElEstado() throws Exception {
        darDeAltaFeriado("LSE", "Feriado de prueba SCRUM-47");

        mockMvc.perform(get("/api/v1/mercados/LSE/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abierto").value(false))
                .andExpect(jsonPath("$.restricciones[?(@.codigo == 'FERIADO')]").exists());
    }

    @Test
    void cambiosSeAuditanConTraceIdYActorDelJwt() throws Exception {
        darDeAltaRestriccion("NYSE", "Mantenimiento auditado");

        Integer total = jdbc.queryForObject(
                "SELECT count(*) FROM auditoria_evento WHERE trace_id = ?", Integer.class, trace);
        assertThat(total).isEqualTo(1);
        Map<String, Object> evento = jdbc.queryForMap(
                "SELECT accion, entidad, actor_id, resultado, detalle::text AS detalle "
                        + "FROM auditoria_evento WHERE trace_id = ?", trace);
        assertThat(evento).containsEntry("accion", "RESTRICCION_MERCADO_ALTA")
                .containsEntry("entidad", "RESTRICCION_MERCADO")
                .containsEntry("actor_id", actor)
                .containsEntry("resultado", "EXITOSO");
        assertThat((String) evento.get("detalle")).contains("Mantenimiento auditado");
    }

    @Test
    void limpiezaConservaLasSemillas() throws Exception {
        cambiarHorario("NYSE", "Europe/London", "08:00", "16:30");
        darDeAltaFeriado("LSE", "Feriado de prueba SCRUM-47");
        darDeAltaRestriccion("NYSE", "Mantenimiento");

        restaurarSemillas();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM mercado", Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feriado_mercado", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM restriccion_mercado", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT zona_horaria FROM mercado WHERE codigo = 'NYSE'",
                String.class)).isEqualTo("America/New_York");
    }

    private void cambiarHorario(String codigo, String zona, String apertura, String cierre)
            throws Exception {
        mockMvc.perform(put(BASE + "/" + codigo + "/horario")
                        .header("Authorization", "Bearer " + token())
                        .header("X-Trace-Id", trace)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"zonaHoraria":"%s","horaApertura":"%s","horaCierre":"%s"}
                                """.formatted(zona, apertura, cierre)))
                .andExpect(status().isOk());
    }

    private void darDeAltaFeriado(String codigo, String descripcion) throws Exception {
        mockMvc.perform(post(BASE + "/" + codigo + "/feriados")
                        .header("Authorization", "Bearer " + token())
                        .header("X-Trace-Id", trace)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fecha":"%s","descripcion":"%s"}
                                """.formatted(FERIADO_NUEVO, descripcion)))
                .andExpect(status().isCreated());
        mercadosConFeriado.add(codigo);
    }

    private String darDeAltaRestriccion(String codigo, String motivo) throws Exception {
        String respuesta = mockMvc.perform(post(BASE + "/" + codigo + "/restricciones")
                        .header("Authorization", "Bearer " + token())
                        .header("X-Trace-Id", trace)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"motivo":"%s","iniciaEn":"%s","terminaEn":"%s"}
                                """.formatted(motivo,
                                INSTANTE_FIJO.minusSeconds(3600), INSTANTE_FIJO.plusSeconds(3600))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(respuesta);
        String id = json.path("entidadId").asText();
        restriccionesCreadas.add(UUID.fromString(id));
        return id;
    }

    private String token() {
        return token("ADMIN");
    }

    private String token(String rol) {
        Instant ahora = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(authProperties.getJwt().getEmisor())
                .subject(actor.toString())
                .issuedAt(ahora.minusSeconds(10))
                .expiresAt(ahora.plusSeconds(900))
                .claim("rol", rol)
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private static JsonNode restriccionEn(JsonNode restricciones, String id) {
        for (JsonNode restriccion : restricciones) {
            if (id.equals(restriccion.path("id").asText())) {
                return restriccion;
            }
        }
        throw new AssertionError("No se encontró la restricción " + id + " en la respuesta");
    }
}
