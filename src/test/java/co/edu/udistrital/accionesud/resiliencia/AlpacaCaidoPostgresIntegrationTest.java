package co.edu.udistrital.accionesud.resiliencia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ReconciliarOrdenesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * SCRUM-58, resiliencia: la app configurada con Alpaca, pero Alpaca no responde (puerto cerrado).
 * Crear órdenes y consultar la cuenta no dependen del broker; un envío fallido deja la orden
 * marcada para revisión sin duplicarla, y la reconciliación no tumba nada.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AlpacaCaidoPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.saldo-inicial-simulado", () -> "0");
        registry.add("accionesud.integraciones.broker", () -> "alpaca");
        registry.add("accionesud.integraciones.alpaca-ordenes.api-key", () -> "clave-de-prueba");
        registry.add("accionesud.integraciones.alpaca-ordenes.api-secret", () -> "secreto-de-prueba");
        registry.add("accionesud.integraciones.alpaca-ordenes.base-url", () -> "https://127.0.0.1:1");
        registry.add("accionesud.integraciones.alpaca-ordenes.timeout-ms", () -> "500");
        registry.add("accionesud.integraciones.alpaca-ordenes.reconciliacion.habilitado", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired EnviarOrdenAlpacaUseCase enviar;
    @Autowired ReconciliarOrdenesUseCase reconciliar;
    @MockBean PrecioSimulacionPort precios;

    private UUID laura;
    private UUID cuenta;

    @BeforeEach
    void preparar() {
        when(precios.obtener(anyString(), anyBoolean())).thenAnswer(inv -> new PrecioSimulacion(
                inv.getArgument(0), "NASDAQ", new BigDecimal("100.00"), Instant.now(), false, null, null, true, null));
        laura = UUID.randomUUID();
        cuenta = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Laura', 'Prueba', ?, 'hash')""", laura, laura + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo) VALUES (?, 1, 'MEDIO')",
                laura);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id, saldo_disponible) VALUES (?, ?, 1000.00)",
                cuenta, laura);
    }

    private RequestPostProcessor comoLaura() {
        return user(laura.toString()).roles("INVERSIONISTA");
    }

    @Test
    void crearOrdenesYConsultarLaCuentaNoDependenDeAlpaca() throws Exception {
        mockMvc.perform(post("/api/v1/ordenes").with(comoLaura()).header("Idempotency-Key", "orden-alpaca-caido")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":2}"))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/cuenta/saldo").with(comoLaura())).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT saldo_reservado FROM cuenta_corretaje WHERE id = ?", BigDecimal.class,
                cuenta)).isPositive();
    }

    @Test
    void unEnvioConAlpacaCaidoQuedaParaRevisionSinDuplicarYLaAppSigue() throws Exception {
        int accion = jdbc.queryForObject("SELECT id FROM accion WHERE ticker = 'AAPL'", Integer.class);
        OrdenLocal orden = new OrdenLocal(UUID.randomUUID(), cuenta, accion, laura, "AAPL", OrdenBroker.Lado.COMPRA,
                1, OrdenBroker.Tipo.MARKET, null, null, "trace-alpaca-caido");

        assertThatThrownBy(() -> enviar.enviar(orden)).isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        assertThatThrownBy(() -> enviar.enviar(orden)).isInstanceOf(BrokerOrdenesNoDisponibleException.class);

        // EN_REVISION (incierto) o FALLIDA (seguro que no llegó): nunca queda como si se hubiera enviado.
        assertThat(jdbc.queryForObject("SELECT estado_orden_id FROM orden WHERE id = ?", Integer.class, orden.id()))
                .isIn(8, 9);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orden WHERE client_order_id = ?", Integer.class,
                orden.clientOrderId())).isEqualTo(1);
        // Una orden creada por la API (sin client_order_id) no debe trabar la reconciliación de las de Alpaca.
        mockMvc.perform(post("/api/v1/ordenes").with(comoLaura()).header("Idempotency-Key", "orden-normal")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":1}"))
                .andExpect(status().isCreated());
        int historialAntes = jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id = ?",
                Integer.class, orden.id());
        assertThatCode(reconciliar::reconciliar).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id = ?",
                Integer.class, orden.id())).isGreaterThanOrEqualTo(historialAntes);
        mockMvc.perform(get("/api/v1/cuenta/saldo").with(comoLaura())).andExpect(status().isOk());
    }

    @Test
    void laReconciliacionNoTocaOrdenesLocalesQueNuncaSeEnviaronAunqueTenganClientOrderId() throws Exception {
        String respuesta = mockMvc.perform(post("/api/v1/ordenes").with(comoLaura())
                        .header("Idempotency-Key", "orden-migrada").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":1}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID migrada = UUID.fromString(com.jayway.jsonpath.JsonPath.read(respuesta, "$.id"));
        // Igual que hizo V16 con las órdenes que ya existían: client_order_id = id, sin ningún intento de envío.
        jdbc.update("UPDATE orden SET client_order_id = ? WHERE id = ?", migrada.toString(), migrada);
        int historialAntes = jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id = ?",
                Integer.class, migrada);

        reconciliar.reconciliar();

        assertThat(jdbc.queryForObject("SELECT estado_orden_id FROM orden WHERE id = ?", Integer.class, migrada))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT estado_externo FROM orden WHERE id = ?", String.class, migrada))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id = ?",
                Integer.class, migrada)).isEqualTo(historialAntes);
    }

    @Test
    void unEnvioInciertoSiSigueEnLaReconciliacion() {
        int accion = jdbc.queryForObject("SELECT id FROM accion WHERE ticker = 'AAPL'", Integer.class);
        OrdenLocal orden = new OrdenLocal(UUID.randomUUID(), cuenta, accion, laura, "AAPL", OrdenBroker.Lado.COMPRA,
                1, OrdenBroker.Tipo.MARKET, null, null, "trace-incierto");
        assertThatThrownBy(() -> enviar.enviar(orden)).isInstanceOf(BrokerOrdenesNoDisponibleException.class);
        // Se simula un resultado incierto: hubo intento y Alpaca pudo haberla recibido.
        jdbc.update("UPDATE orden SET estado_orden_id = 8, estado_externo = 'unknown' WHERE id = ?", orden.id());
        int historialAntes = jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id = ?",
                Integer.class, orden.id());

        reconciliar.reconciliar();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM orden_historial_estado WHERE orden_id = ?",
                Integer.class, orden.id())).isGreaterThan(historialAntes);
    }
}
