package co.edu.udistrital.accionesud.dashboard;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Panel del inversionista con las posiciones reales de la base y el catálogo de acciones. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DashboardPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.saldo-inicial-simulado", () -> "0");
    }

    @Autowired MockMvc mockMvc;

    private UUID laura;

    @BeforeEach
    void preparar() {
        laura = UUID.randomUUID();
        UUID cuenta = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Laura', 'Prueba', ?, 'hash')""", laura, laura + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo) VALUES (?, 1, 'MEDIO')",
                laura);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id, saldo_disponible) VALUES (?, ?, 100.00)",
                cuenta, laura);
        jdbc.update("""
                INSERT INTO posicion (cuenta_id, accion_id, cantidad, precio_promedio_compra)
                VALUES (?, (SELECT id FROM accion WHERE ticker = 'AAPL'), 3, 150.00)""", cuenta);
    }

    @Test
    void usaLasPosicionesRealesYElCatalogoSinInventarMetricasDiarias() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard").with(user(laura.toString()).roles("INVERSIONISTA")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accionesInteres.length()").value(1))
                .andExpect(jsonPath("$.accionesInteres[0].ticker").value("AAPL"))
                .andExpect(jsonPath("$.accionesInteres[0].nombre").value("Apple Inc."))
                .andExpect(jsonPath("$.accionesInteres[0].mercado").value("NASDAQ"))
                // Sin cierre anterior no hay variación ni ganancia del día: no se manda un número engañoso.
                .andExpect(jsonPath("$.accionesInteres[0].variacionPorcentaje").doesNotExist())
                .andExpect(jsonPath("$.portafolio.numeroPosiciones").value(1))
                .andExpect(jsonPath("$.portafolio.gananciaPerdidaDia").doesNotExist())
                .andExpect(jsonPath("$.alertas.length()").value(0));
    }

    @Test
    void soloElInversionistaVeSuPanel() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/dashboard").with(user(UUID.randomUUID().toString()).roles("COMISIONISTA")))
                .andExpect(status().isForbidden());
    }
}
