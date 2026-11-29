package co.edu.udistrital.accionesud.seguimiento.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.seguimiento.application.port.out.CatalogoPreciosPort;
import co.edu.udistrital.accionesud.seguimiento.application.service.SeguimientoService;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.out.persistence.SeguimientoJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoPremiumPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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

/** SCRUM-55 sobre Postgres: HTTP, premium real (tabla suscripcion), disparo, auditoría y notificación. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SeguimientoPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.actualizador-habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.cache.tipo", () -> "memoria");
        registry.add("accionesud.alertas.evaluador-habilitado", () -> "false");
        registry.add("accionesud.notificaciones.canales.email", () -> "simulado");
    }

    @Autowired MockMvc mvc;
    @Autowired AccesoPremiumPort premium;
    @Autowired TransaccionPort transaccion;
    @Autowired RegistradorAuditoria registrador;
    @Autowired PublicadorEventosPort publicador;

    private UUID laura;
    private UUID basico;

    @BeforeEach
    void preparar() {
        laura = crearInversionista("Laura");
        basico = crearInversionista("Basico");
        jdbc.update("""
                INSERT INTO suscripcion (id, inversionista_id, plan_id, estado, inicia_en)
                VALUES (?, ?, 1, 'ACTIVA', now())""", UUID.randomUUID(), laura);
    }

    private UUID crearInversionista(String nombre) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, 1, 1, ?, 'Prueba', ?, 'hash')""", id, nombre, nombre + "-" + id + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id) VALUES (?, 1)", id);
        return id;
    }

    private static RequestPostProcessor como(UUID id) {
        return user(id.toString()).roles("INVERSIONISTA");
    }

    private ResultActions enviar(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder solicitud,
                                 UUID usuario, String cuerpo) throws Exception {
        return mvc.perform(solicitud.with(como(usuario)).contentType(MediaType.APPLICATION_JSON).content(cuerpo));
    }

    private String crearAlerta(String condicion, String precio) throws Exception {
        String respuesta = enviar(post("/api/v1/alertas"), laura,
                "{\"ticker\":\"AAPL\",\"condicion\":\"" + condicion + "\",\"precioObjetivo\":\"" + precio + "\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(respuesta, "$.id");
    }

    @Test
    void sinSuscripcionActivaRecibeFuncionPremium() throws Exception {
        mvc.perform(get("/api/v1/watchlist").with(como(basico)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("FUNCION_PREMIUM"));
        enviar(post("/api/v1/alertas"), basico, "{\"ticker\":\"AAPL\",\"condicion\":\"POR_ENCIMA\",\"precioObjetivo\":\"1\"}")
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/watchlist").with(user(UUID.randomUUID().toString()).roles("COMISIONISTA")))
                .andExpect(status().isForbidden());
    }

    @Test
    void administraLaWatchlist() throws Exception {
        enviar(post("/api/v1/watchlist"), laura, "{\"ticker\":\"aapl\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("AAPL"))
                .andExpect(jsonPath("$.moneda").value("USD"))
                .andExpect(jsonPath("$.activa").value(true));
        enviar(post("/api/v1/watchlist"), laura, "{\"ticker\":\"AAPL\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("ELEMENTO_ACTIVO"));
        mvc.perform(delete("/api/v1/watchlist/AAPL").with(como(laura)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activa").value(false));
        enviar(post("/api/v1/watchlist"), laura, "{\"ticker\":\"AAPL\"}")
                .andExpect(jsonPath("$.codigo").value("ELEMENTO_ELIMINADO"));
        enviar(patch("/api/v1/watchlist/AAPL"), laura, "{\"activa\":true}")
                .andExpect(jsonPath("$.activa").value(true));
        enviar(post("/api/v1/watchlist"), laura, "{\"ticker\":\"NOEXISTE\"}")
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/watchlist").with(como(laura)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].nombre").exists());
    }

    @Test
    void administraAlertasYSoloElDuenoLasCambia() throws Exception {
        String id = crearAlerta("POR_ENCIMA", "190");
        enviar(post("/api/v1/alertas"), laura, "{\"ticker\":\"AAPL\",\"condicion\":\"POR_ENCIMA\",\"precioObjetivo\":\"190.00\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("ALERTA_ACTIVA"));
        enviar(post("/api/v1/alertas"), laura, "{\"ticker\":\"AAPL\",\"condicion\":\"VARIACION_DIARIA\",\"precioObjetivo\":\"5\"}")
                .andExpect(status().isBadRequest());

        UUID otro = crearInversionista("Otro");
        jdbc.update("INSERT INTO suscripcion (id, inversionista_id, plan_id, estado, inicia_en) VALUES (?, ?, 1, 'ACTIVA', now())",
                UUID.randomUUID(), otro);
        mvc.perform(delete("/api/v1/alertas/" + id).with(como(otro)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("ALERTA_NO_ENCONTRADA"));
        mvc.perform(get("/api/v1/alertas").with(como(otro))).andExpect(jsonPath("$.length()").value(0));

        mvc.perform(delete("/api/v1/alertas/" + id).with(como(laura)))
                .andExpect(jsonPath("$.activa").value(false));
        enviar(patch("/api/v1/alertas/" + id), laura, "{\"activa\":true}")
                .andExpect(jsonPath("$.activa").value(true))
                .andExpect(jsonPath("$.precioObjetivo").value("190.00"));
    }

    @Test
    void unaAlertaCumplidaSeDisparaUnaVezConAuditoriaYNotificacion() throws Exception {
        String id = crearAlerta("POR_ENCIMA", "190");
        CatalogoPreciosPort precios = new CatalogoPreciosPort() {
            @Override
            public Optional<AccionCatalogo> accion(String ticker) {
                return Optional.of(new AccionCatalogo(ticker, ticker, "USD"));
            }

            @Override
            public Optional<PrecioActual> precio(String ticker) {
                return Optional.of(new PrecioActual(new BigDecimal("195.50"), false));
            }
        };
        SeguimientoService evaluador = new SeguimientoService(new SeguimientoJdbcAdapter(jdbc), precios, premium,
                transaccion, registrador, publicador, Clock.systemUTC());

        // La base se comparte entre pruebas: puede haber otras alertas activas que también se cumplan.
        assertThat(evaluador.evaluar()).isGreaterThanOrEqualTo(1);
        assertThat(evaluador.evaluar()).isZero();

        Map<String, Object> fila = jdbc.queryForMap(
                "SELECT activa, ultima_activacion_en FROM alerta_precio WHERE id = ?::uuid", id);
        assertThat(fila.get("activa")).isEqualTo(false);
        assertThat(fila.get("ultima_activacion_en")).isNotNull();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria_evento
                WHERE accion = 'ALERTA_PRECIO_DISPARADA' AND entidad_id = ? AND detalle ->> 'precio' = '195.50'""",
                Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM notificacion WHERE usuario_id = ? AND tipo = 'ALERTA_PRECIO'",
                Integer.class, laura)).isEqualTo(1);
        mvc.perform(get("/api/v1/alertas").with(como(laura)))
                .andExpect(jsonPath("$[0].activa").value(false))
                .andExpect(jsonPath("$[0].ultimaActivacionEn").exists());
    }
}
