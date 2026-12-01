package co.edu.udistrital.accionesud.seguridad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * SCRUM-58, seguridad: recorre todos los endpoints con cada rol y sin credenciales, y prueba
 * ataques concretos (tokens alterados, fuerza bruta, entradas maliciosas) contra la app real.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SeguridadEndpointsPostgresIntegrationTest extends PostgresSpringSupport {

    private static final String EMISOR = "acciones-ud";
    private static final List<String> ROLES = List.of("INVERSIONISTA", "COMISIONISTA", "ADMIN", "LEGAL",
            "JUNTA_DIRECTIVA");

    /** Rutas que responden sin token a propósito (catálogo de mercados, autenticación y webhooks firmados). */
    private static final List<String> PUBLICAS = List.of("/api/v1/mercados", "/api/v1/auth/registro",
            "/api/v1/auth/login", "/api/v1/auth/mfa/", "/api/v1/auth/refresh", "/api/v1/pagos/stripe/webhook",
            "/api/v1/suscripciones/stripe/webhook");

    /** Endpoints que dependen de un servicio externo sin configurar en la prueba: 502/503 es lo esperado. */
    private static final Set<String> DEPENDEN_DE_EXTERNOS = Set.of("GET /api/v1/acciones/{ticker}/cotizacion",
            "POST /api/v1/pagos/stripe/webhook", "POST /api/v1/suscripciones/stripe/webhook");

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired JwtEncoder encoder;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapeos;

    private final Map<String, UUID> usuarios = new LinkedHashMap<>();

    @BeforeEach
    void preparar() {
        for (int i = 0; i < ROLES.size(); i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                    VALUES (?, ?, 1, ?, 'Prueba', ?, 'hash')""", id, i + 1, ROLES.get(i), id + "@example.test");
            usuarios.put(ROLES.get(i), id);
        }
        UUID inversionista = usuarios.get("INVERSIONISTA");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo) VALUES (?, 1, 'MEDIO')",
                inversionista);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id, saldo_disponible) VALUES (?, ?, 1000)",
                UUID.randomUUID(), inversionista);
        jdbc.update("""
                INSERT INTO comisionista (usuario_id, numero_licencia, entidad_certificadora, certificado_desde, activo)
                VALUES (?, ?, 'AMV', ?, TRUE)""", usuarios.get("COMISIONISTA"), "LIC-" + UUID.randomUUID(),
                LocalDate.now().minusYears(1));
    }

    // ------------------------------------------------------------------ recorrido de endpoints

    private record Endpoint(RequestMethod metodo, String patron) {
        String clave() {
            return metodo + " " + patron;
        }

        String ruta() {
            return patron.replace("{ticker}", "AAPL").replace("{codigo}", "NYSE").replace("{fecha}", "2026-12-25")
                    .replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
        }

        boolean publico() {
            return PUBLICAS.stream().anyMatch(patron::startsWith);
        }
    }

    /** Todos los endpoints de la API registrados en la app (menos los de apoyo de las pruebas). */
    private List<Endpoint> endpoints() {
        List<Endpoint> lista = new ArrayList<>();
        mapeos.getHandlerMethods().keySet().forEach(info -> {
            if (info.getPathPatternsCondition() == null) {
                return;
            }
            for (String patron : info.getPathPatternsCondition().getPatternValues()) {
                if (patron.startsWith("/api/") && !patron.startsWith("/api/v1/test/")
                        && !patron.equals("/api/v1/admin/ping")) {
                    info.getMethodsCondition().getMethods().forEach(m -> lista.add(new Endpoint(m, patron)));
                }
            }
        });
        assertThat(lista).hasSizeGreaterThan(40);
        return lista;
    }

    private int llamar(Endpoint endpoint, String rol) throws Exception {
        MockHttpServletRequestBuilder peticion = request(HttpMethod.valueOf(endpoint.metodo().name()), endpoint.ruta())
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (endpoint.metodo() != RequestMethod.GET && endpoint.metodo() != RequestMethod.DELETE) {
            peticion.contentType(MediaType.APPLICATION_JSON).content("{}");
        }
        if (rol != null) {
            peticion.with(user(usuarios.get(rol).toString()).roles(rol));
        }
        return mockMvc.perform(peticion).andReturn().getResponse().getStatus();
    }

    @Test
    void todoEndpointPrivadoExigeToken() throws Exception {
        List<String> abiertos = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            int estado = llamar(e, null);
            if (e.publico() == (estado == 401)) {
                abiertos.add(e.clave() + " -> " + estado);
            }
        }
        assertThat(abiertos).as("privados sin 401 o públicos que piden token").isEmpty();
    }

    @Test
    void ningunRolProvocaErroresInternos() throws Exception {
        List<String> fallas = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            for (String rol : ROLES) {
                int estado = llamar(e, rol);
                boolean esperado = DEPENDEN_DE_EXTERNOS.contains(e.clave()) && (estado == 502 || estado == 503);
                if (estado >= 500 && !esperado) {
                    fallas.add(e.clave() + " como " + rol + " -> " + estado);
                }
            }
        }
        assertThat(fallas).isEmpty();
    }

    @Test
    void soloAdminEntraAAdministracion() throws Exception {
        List<String> fallas = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            if (!e.patron().startsWith("/api/v1/admin/")) {
                continue;
            }
            for (String rol : ROLES) {
                int estado = llamar(e, rol);
                if (rol.equals("ADMIN") ? estado == 403 : estado != 403) {
                    fallas.add(e.clave() + " como " + rol + " -> " + estado);
                }
            }
        }
        assertThat(fallas).isEmpty();
    }

    // ------------------------------------------------------------------ tokens

    private String token(SecretKeySpec llave, String emisor, String sub, String rol, Instant expira) {
        JwtEncoder conLlave = llave == null ? encoder : new NimbusJwtEncoder(new ImmutableSecret<>(llave));
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(emisor).subject(sub).issuedAt(expira.minusSeconds(900))
                .expiresAt(expira).claim("rol", rol).build();
        return conLlave.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private int conToken(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/perfil").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus();
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void soloAceptaTokensFirmadosVigentesYDelEmisor() throws Exception {
        String inversionista = usuarios.get("INVERSIONISTA").toString();
        Instant futuro = Instant.now().plusSeconds(600);
        String valido = token(null, EMISOR, inversionista, "INVERSIONISTA", futuro);
        assertThat(conToken(valido)).isEqualTo(200);

        // Cambiar el rol del payload sin volver a firmar.
        String[] partes = valido.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(partes[1]), StandardCharsets.UTF_8)
                .replace("INVERSIONISTA", "ADMIN");
        assertThat(conToken(partes[0] + "." + b64(payload) + "." + partes[2])).isEqualTo(401);
        // Algoritmo "none" sin firma.
        assertThat(conToken(b64("{\"alg\":\"none\"}") + "." + partes[1] + ".")).isEqualTo(401);
        // Firmado con otra llave, vencido o de otro emisor.
        SecretKeySpec otra = new SecretKeySpec("otra-llave-de-32-bytes-o-mas-para-atacar".getBytes(StandardCharsets.UTF_8),
                "HmacSHA256");
        assertThat(conToken(token(otra, EMISOR, inversionista, "INVERSIONISTA", futuro))).isEqualTo(401);
        assertThat(conToken(token(null, EMISOR, inversionista, "INVERSIONISTA", Instant.now().minusSeconds(60))))
                .isEqualTo(401);
        assertThat(conToken(token(null, "otro-emisor", inversionista, "INVERSIONISTA", futuro))).isEqualTo(401);
        assertThat(conToken("no-es-un-jwt")).isEqualTo(401);
    }

    // ------------------------------------------------------------------ fuerza bruta

    private int login(String correo, String ipRemota, String ipFalsa) throws Exception {
        var peticion = post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correo\":\"" + correo + "\",\"contrasena\":\"Incorrecta123*\"}")
                .with(r -> {
                    r.setRemoteAddr(ipRemota);
                    return r;
                });
        if (ipFalsa != null) {
            peticion.header("X-Forwarded-For", ipFalsa);
        }
        return mockMvc.perform(peticion).andReturn().getResponse().getStatus();
    }

    @Test
    void cambiarXForwardedForNoSaltaElLimiteDeIntentos() throws Exception {
        String correo = "victima-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 5; i++) {
            assertThat(login(correo, "203.0.113.7", "10.0.0." + i)).isEqualTo(401);
        }
        assertThat(login(correo, "203.0.113.7", "10.0.0.99")).isEqualTo(429);
    }

    @Test
    void unAtaqueDesdeMuchasIpsTambienSeDetiene() throws Exception {
        String correo = "victima-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 20; i++) {
            assertThat(login(correo, "198.51.100." + i, null)).isEqualTo(401);
        }
        assertThat(login(correo, "198.51.100.200", null)).isEqualTo(429);
    }

    // ------------------------------------------------------------------ entradas y respuestas

    @Test
    void entradasMaliciosasNoRompenNadaNiFiltranDetalles() throws Exception {
        var inversionista = user(usuarios.get("INVERSIONISTA").toString()).roles("INVERSIONISTA");
        for (String q : List.of("' OR '1'='1", "'; DROP TABLE usuario; --", "%", "_", "\\")) {
            mockMvc.perform(get("/api/v1/acciones").param("q", q).with(inversionista)).andExpect(status().isOk());
        }
        for (String ruta : List.of("/api/v1/acciones/AAPL'--", "/api/v1/acciones/..%2F..%2Fetc",
                "/api/v1/notificaciones/no-es-uuid/leida")) {
            int estado = mockMvc.perform(get(ruta).with(inversionista)).andReturn().getResponse().getStatus();
            assertThat(estado).as(ruta).isBetween(400, 499);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario", Integer.class)).isPositive();

        String error = mockMvc.perform(get("/api/v1/test/error").with(inversionista))
                .andExpect(status().isInternalServerError()).andReturn().getResponse().getContentAsString();
        assertThat(error).doesNotContain("Exception", "at co.edu", "java.");
    }

    @Test
    void lasRespuestasTraenCabecerasDeSeguridad() throws Exception {
        mockMvc.perform(get("/api/v1/perfil").with(user(usuarios.get("INVERSIONISTA").toString())
                        .roles("INVERSIONISTA")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
    }
}
