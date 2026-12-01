package co.edu.udistrital.accionesud.administracion.infrastructure;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudRolUsuario;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarRolesUseCase;
import co.edu.udistrital.accionesud.administracion.domain.exception.UltimoAdministradorException;
import co.edu.udistrital.accionesud.administracion.domain.port.out.AdministracionRepositoryPort;
import co.edu.udistrital.accionesud.administracion.infrastructure.adapter.out.persistence.AdministracionJdbcAdapter;
import co.edu.udistrital.accionesud.auth.infrastructure.config.AuthProperties;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SCRUM-48 contra PostgreSQL real: la BD es la fuente de verdad y cada cambio admin se ve en la
 * consulta siguiente. Se omite sin Docker en local; el guard del CI exige que se ejecute.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdministracionPostgresIntegrationTest extends PostgresSpringSupport {

    private static final String BASE = "/api/v1/admin";
    private static final String CLAVE_PORCENTAJE = "comision.porcentaje";

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.demo.habilitado", () -> "false");
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.actualizador-habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.cache.tipo", () -> "memoria");
        registry.add("management.health.redis.enabled", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired AdministracionRepositoryPort repositorio;
    @Autowired AdministrarRolesUseCase administrarRoles;
    @Autowired ParametrosPort parametros;
    @Autowired JwtEncoder jwtEncoder;
    @Autowired AuthProperties authProperties;

    private final List<UUID> usuariosCreados = new ArrayList<>();
    private Map<String, Object> parametroOriginal;

    @BeforeEach
    void capturarParametro() {
        parametroOriginal = jdbc.queryForMap(
                "SELECT valor, descripcion FROM parametro_sistema WHERE clave = ?", CLAVE_PORCENTAJE);
    }

    @AfterEach
    void limpiarDatosCreados() {
        if (parametroOriginal != null) {
            jdbc.update("UPDATE parametro_sistema SET valor = ?, descripcion = ? WHERE clave = ?",
                    parametroOriginal.get("valor"), parametroOriginal.get("descripcion"), CLAVE_PORCENTAJE);
            parametros.invalidar();
        }
        for (UUID id : usuariosCreados) {
            jdbc.update("DELETE FROM comisionista WHERE usuario_id = ?", id);
        }
        for (UUID id : usuariosCreados) {
            jdbc.update("DELETE FROM usuario WHERE id = ?", id);
        }
        usuariosCreados.clear();
    }

    @Test
    void administracionUsaAdaptadorJdbc() {
        assertThat(repositorio).isInstanceOf(AdministracionJdbcAdapter.class);
    }

    @Test
    void listaUsuariosConNombreRolYCertificacionVigente() throws Exception {
        LocalDate hoy = LocalDate.now(ZoneOffset.UTC);
        UUID certificadoVigente = crearUsuario(2, 1);
        UUID certificadoVencido = crearUsuario(2, 1);
        UUID otroRol = crearUsuario(1, 1);
        insertarCertificacion(certificadoVigente, hoy.minusDays(5), hoy.plusDays(5), true);
        insertarCertificacion(certificadoVencido, hoy.minusDays(20), hoy.minusDays(1), true);

        String contenido = mockMvc.perform(get(BASE + "/usuarios")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode usuarios = new ObjectMapper().readTree(contenido);

        JsonNode vigente = usuarioEn(usuarios, certificadoVigente);
        assertThat(vigente.path("nombre").asText()).isEqualTo("Usuario " + certificadoVigente);
        assertThat(vigente.path("rol").asText()).isEqualTo("COMISIONISTA");
        assertThat(vigente.path("certificado").asBoolean()).isTrue();

        JsonNode vencido = usuarioEn(usuarios, certificadoVencido);
        assertThat(vencido.path("rol").asText()).isEqualTo("COMISIONISTA");
        assertThat(vencido.path("certificado").asBoolean()).isFalse();

        JsonNode inversionista = usuarioEn(usuarios, otroRol);
        assertThat(inversionista.path("rol").asText()).isEqualTo("INVERSIONISTA");
        assertThat(inversionista.path("certificado").asBoolean()).isFalse();
    }

    @Test
    void cambioDeRolPersisteYLaAuditoriaGuardaActorYTraceId() throws Exception {
        UUID usuario = crearUsuario(1, 1);
        UUID actor = crearUsuario(3, 1);
        String trace = UUID.randomUUID().toString();

        mockMvc.perform(put(BASE + "/usuarios/" + usuario + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", actor))
                        .header("X-Trace-Id", trace)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"LEGAL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rol").value("LEGAL"));

        assertThat(jdbc.queryForObject("SELECT rol_id FROM usuario WHERE id = ?", Integer.class, usuario))
                .isEqualTo(4);
        assertThat(repositorio.buscarUsuario(usuario).orElseThrow().rol()).isEqualTo("LEGAL");

        Map<String, Object> auditoria = jdbc.queryForMap(
                "SELECT actor_id, entidad, entidad_id, detalle FROM auditoria_evento WHERE trace_id = ?", trace);
        assertThat(auditoria.get("actor_id")).isEqualTo(actor);
        assertThat(auditoria.get("entidad")).isEqualTo("USUARIO");
        assertThat(auditoria.get("entidad_id")).isEqualTo(usuario.toString());
        assertThat(auditoria.get("detalle").toString()).contains("LEGAL");
    }

    @Test
    void retirosConcurrentesDeLosDosUltimosAdministradoresConservanUno() throws Exception {
        UUID primero = crearUsuario(3, 1);
        UUID segundo = crearUsuario(3, 1);
        UUID actor = UUID.randomUUID();
        CountDownLatch listos = new CountDownLatch(2);
        CountDownLatch inicio = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try (Connection bloqueo = jdbc.getDataSource().getConnection()) {
            bloqueo.setAutoCommit(false);
            try (PreparedStatement statement = bloqueo.prepareStatement("""
                    SELECT id FROM usuario WHERE id IN (?, ?) ORDER BY id FOR UPDATE
                    """)) {
                statement.setObject(1, primero);
                statement.setObject(2, segundo);
                statement.executeQuery().close();
            }

            Future<Boolean> retiroPrimero = executor.submit(() -> retirarRolAdmin(primero, actor, listos, inicio));
            Future<Boolean> retiroSegundo = executor.submit(() -> retirarRolAdmin(segundo, actor, listos, inicio));
            assertThat(listos.await(5, TimeUnit.SECONDS)).isTrue();
            inicio.countDown();

            // El bloqueo externo obliga a ambas operaciones a llegar a la sección crítica a la vez.
            Thread.sleep(300);
            assertThat(retiroPrimero.isDone()).isFalse();
            assertThat(retiroSegundo.isDone()).isFalse();
            bloqueo.commit();

            assertThat(List.of(retiroPrimero.get(10, TimeUnit.SECONDS), retiroSegundo.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            long administradoresRestantes = List.of(primero, segundo).stream()
                    .map(id -> repositorio.buscarUsuario(id).orElseThrow())
                    .filter(usuario -> "ADMIN".equals(usuario.rol()))
                    .count();
            assertThat(administradoresRestantes).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean retirarRolAdmin(UUID usuarioId, UUID actorId,
                                    CountDownLatch listos, CountDownLatch inicio) throws Exception {
        listos.countDown();
        assertThat(inicio.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            administrarRoles.cambiarRol(usuarioId, new SolicitudRolUsuario("LEGAL"), actorId);
            return true;
        } catch (UltimoAdministradorException esperado) {
            return false;
        }
    }

    @Test
    void asignarComisionistaExigeCertificacionAprobadaEnBase() throws Exception {
        UUID usuario = crearUsuario(1, 1);
        String licencia = "LIC-" + UUID.randomUUID();

        mockMvc.perform(put(BASE + "/usuarios/" + usuario + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"COMISIONISTA\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));

        mockMvc.perform(put(BASE + "/comisionistas/" + usuario + "/certificacion")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"numeroLicencia\":\"" + licencia + "\","
                                + "\"entidadCertificadora\":\"AMV\","
                                + "\"certificadoDesde\":\"2025-01-01\","
                                + "\"certificadoHasta\":\"2027-12-31\","
                                + "\"activo\":true}"))
                .andExpect(status().isOk());

        mockMvc.perform(put(BASE + "/usuarios/" + usuario + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"COMISIONISTA\"}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT rol_id FROM usuario WHERE id = ?", Integer.class, usuario))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT numero_licencia FROM comisionista WHERE usuario_id = ?",
                String.class, usuario)).isEqualTo(licencia);
    }

    @Test
    void licenciaDuplicadaSeRechazaEnBase() throws Exception {
        UUID primero = crearUsuario(1, 1);
        UUID segundo = crearUsuario(1, 1);
        String licencia = "LIC-" + UUID.randomUUID();
        aprobar(primero, licencia).andExpect(status().isOk());

        aprobar(segundo, licencia)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("LICENCIA_COMISIONISTA_DUPLICADA"));

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM comisionista WHERE numero_licencia = ?", Integer.class, licencia))
                .isEqualTo(1);
    }

    @Test
    void parametroActualizadoInvalidaLaCacheYSeVeEnLaConsultaPosterior() throws Exception {
        assertThat(parametros.obtenerDecimal(CLAVE_PORCENTAJE)).contains(new BigDecimal("2.00"));

        mockMvc.perform(put(BASE + "/parametros/" + CLAVE_PORCENTAJE)
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":\"2.50\",\"descripcion\":\"Porcentaje SCRUM-48\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valor").value("2.50"));

        assertThat(parametros.obtenerDecimal(CLAVE_PORCENTAJE)).contains(new BigDecimal("2.50"));
        assertThat(jdbc.queryForObject("SELECT valor FROM parametro_sistema WHERE clave = ?",
                String.class, CLAVE_PORCENTAJE)).isEqualTo("2.50");

        mockMvc.perform(get(BASE + "/parametros")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].clave").value(CLAVE_PORCENTAJE))
                .andExpect(jsonPath("$[0].valor").value("2.50"));
    }

    private org.springframework.test.web.servlet.ResultActions aprobar(UUID usuario, String licencia)
            throws Exception {
        return mockMvc.perform(put(BASE + "/comisionistas/" + usuario + "/certificacion")
                .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"numeroLicencia\":\"" + licencia + "\","
                        + "\"entidadCertificadora\":\"AMV\","
                        + "\"certificadoDesde\":\"2025-01-01\","
                        + "\"activo\":false}"));
    }

    private UUID crearUsuario(int rolId, int estadoId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, rolId, estadoId, "Usuario " + id,
                "scrum48-" + id + "@accionesud.local", "hash-de-prueba");
        usuariosCreados.add(id);
        return id;
    }

    private void insertarCertificacion(UUID usuarioId, LocalDate desde, LocalDate hasta, boolean activa) {
        jdbc.update("""
                INSERT INTO comisionista (usuario_id, numero_licencia, entidad_certificadora,
                                          certificado_desde, certificado_hasta, activo)
                VALUES (?, ?, 'AMV', ?, ?, ?)
                """, usuarioId, "LIC-LISTADO-" + usuarioId, java.sql.Date.valueOf(desde),
                java.sql.Date.valueOf(hasta), activa);
    }

    private static JsonNode usuarioEn(JsonNode usuarios, UUID id) {
        for (JsonNode usuario : usuarios) {
            if (id.toString().equals(usuario.path("id").asText())) {
                return usuario;
            }
        }
        throw new AssertionError("No se encontró el usuario " + id + " en la respuesta");
    }

    private String token(String rol, UUID sujeto) {
        Instant ahora = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(authProperties.getJwt().getEmisor())
                .subject(sujeto.toString())
                .issuedAt(ahora.minusSeconds(10))
                .expiresAt(ahora.plusSeconds(900))
                .claim("rol", rol)
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
}
