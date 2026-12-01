package co.edu.udistrital.accionesud.resiliencia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * SCRUM-58, resiliencia: el flujo central sigue funcionando con los servicios periféricos caídos.
 *
 * <p>En este contexto no hay Redis (caché de cotizaciones), ni servidor SMTP, ni proveedores de
 * mercado, ni Stripe configurado, y además un consumidor de eventos falla siempre.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ServiciosPerifericosCaidosPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.saldo-inicial-simulado", () -> "0");
        // Puertos cerrados: Redis y SMTP no responden.
        registry.add("spring.data.redis.port", () -> "1");
        registry.add("spring.mail.port", () -> "1");
    }

    /** Consumidor de eventos que siempre falla: no debe tumbar la operación que publicó el evento. */
    @TestConfiguration
    static class ConsumidorRoto {
        static final AtomicInteger FALLOS = new AtomicInteger();

        @Bean
        ConsumidorQueFalla consumidorQueFalla() {
            return new ConsumidorQueFalla();
        }
    }

    static class ConsumidorQueFalla {
        @org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
        @EventListener
        public void alRecibir(EventoDominio evento) {
            ConsumidorRoto.FALLOS.incrementAndGet();
            throw new IllegalStateException("consumidor caído a propósito");
        }
    }

    @Autowired MockMvc mockMvc;

    private UUID laura;

    @BeforeEach
    void preparar() {
        laura = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Laura', 'Prueba', ?, 'hash')""", laura, laura + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo) VALUES (?, 1, 'MEDIO')",
                laura);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id, saldo_disponible) VALUES (?, ?, 500.00)",
                UUID.randomUUID(), laura);
    }

    private RequestPostProcessor comoLaura() {
        return user(laura.toString()).roles("INVERSIONISTA");
    }

    private BigDecimal saldo() {
        return jdbc.queryForObject("SELECT saldo_disponible FROM cuenta_corretaje WHERE inversionista_id = ?",
                BigDecimal.class, laura);
    }

    @Test
    void depositosYRetirosSiguenFuncionandoAunqueFalleUnConsumidorDeEventos() throws Exception {
        int fallosAntes = ConsumidorRoto.FALLOS.get();

        mockMvc.perform(post("/api/v1/cuenta/depositos").with(comoLaura()).header("Idempotency-Key", "dep-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"monto\":250.00}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/cuenta/retiros").with(comoLaura()).header("Idempotency-Key", "ret-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"monto\":100.00}"))
                .andExpect(status().isCreated());

        assertThat(saldo()).isEqualByComparingTo("650.00");
        assertThat(ConsumidorRoto.FALLOS.get()).isGreaterThan(fallosAntes);
        // El aviso en la campana no depende de Redis ni del correo.
        mockMvc.perform(get("/api/v1/notificaciones").with(comoLaura()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contenido.length()").value(2));
    }

    @Test
    void lasConsultasCentralesRespondenSinRedisNiProveedores() throws Exception {
        for (String ruta : java.util.List.of("/api/v1/cuenta/saldo", "/api/v1/cuenta/movimientos", "/api/v1/perfil",
                "/api/v1/portafolio", "/api/v1/portafolio/posiciones", "/api/v1/acciones", "/api/v1/acciones/AAPL",
                "/api/v1/notificaciones", "/api/v1/suscripciones/planes")) {
            mockMvc.perform(get(ruta).with(comoLaura())).andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/v1/mercados")).andExpect(status().isOk());
    }

    @Test
    void sinCotizacionLasOperacionesQueLaNecesitanFallanConUnCodigoClaroYSinReservar() throws Exception {
        mockMvc.perform(get("/api/v1/acciones/AAPL/cotizacion").with(comoLaura()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.codigo").value("PROVEEDOR_NO_DISPONIBLE"));

        var respuestaOrden = mockMvc.perform(post("/api/v1/ordenes").with(comoLaura()).header("Idempotency-Key", "o-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":1}"))
                .andReturn().getResponse();
        assertThat(respuestaOrden.getStatus()).isEqualTo(422);
        assertThat(respuestaOrden.getContentAsString()).contains("PROVEEDOR_NO_DISPONIBLE");
        assertThat(saldo()).isEqualByComparingTo("500.00");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM orden o JOIN cuenta_corretaje c ON c.id = o.cuenta_id
                WHERE c.inversionista_id = ?""", Integer.class, laura)).isZero();
    }

    @Test
    void sinStripeConfiguradoLasRecargasYSuscripcionesRespondenNoDisponible() throws Exception {
        mockMvc.perform(post("/api/v1/cuenta/recargas").with(comoLaura()).header("Idempotency-Key", "rec-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"monto\":50.00}"))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(post("/api/v1/suscripciones/checkout").with(comoLaura())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"planId\":\"MENSUAL\"}"))
                .andExpect(status().isServiceUnavailable());
        assertThat(saldo()).isEqualByComparingTo("500.00");
    }
}
