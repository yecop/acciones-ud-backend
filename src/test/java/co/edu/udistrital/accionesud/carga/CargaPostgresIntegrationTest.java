package co.edu.udistrital.accionesud.carga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * SCRUM-58, carga: muchos inversionistas operando a la vez sobre PostgreSQL real.
 *
 * <p>Cada inversionista crea órdenes (cada una se envía dos veces a la vez con la misma clave,
 * como un reintento del cliente), deposita, retira y consulta. Se verifica que no haya errores
 * 5xx, que ninguna orden se duplique y que el saldo cuadre, y se guardan las latencias en
 * {@code target/carga/resultados.md}. El volumen es moderado para que corra en el CI; con
 * {@code -Dcarga.inversionistas=N} se puede subir.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class CargaPostgresIntegrationTest extends PostgresSpringSupport {

    private static final int INVERSIONISTAS = Integer.getInteger("carga.inversionistas", 40);
    private static final int HILOS = Integer.getInteger("carga.hilos", 24);
    private static final int ORDENES = 4;
    private static final int DEPOSITOS = 3;
    private static final int RETIROS = 2;
    private static final BigDecimal SALDO_INICIAL = new BigDecimal("100000.00");
    private static final BigDecimal DEPOSITO = new BigDecimal("50.00");
    private static final BigDecimal RETIRO = new BigDecimal("20.00");

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.saldo-inicial-simulado", () -> "0");
    }

    @Autowired MockMvc mockMvc;
    @MockBean PrecioSimulacionPort precios;

    private final Map<String, List<Long>> latencias = new ConcurrentHashMap<>();
    private final AtomicInteger errores5xx = new AtomicInteger();
    private final List<String> fallas = Collections.synchronizedList(new ArrayList<>());

    private UUID crearInversionista() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, apellido, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Carga', 'Prueba', ?, 'hash')""", id, id + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id, nivel_riesgo) VALUES (?, 1, 'MEDIO')", id);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id, saldo_disponible) VALUES (?, ?, ?)",
                UUID.randomUUID(), id, SALDO_INICIAL);
        return id;
    }

    private Callable<Void> llamada(String tipo, UUID inversionista, MockHttpServletRequestBuilder peticion,
                                   int... esperados) {
        return () -> {
            long inicio = System.nanoTime();
            int estado = mockMvc.perform(peticion.with(user(inversionista.toString()).roles("INVERSIONISTA")))
                    .andReturn().getResponse().getStatus();
            latencias.computeIfAbsent(tipo, k -> Collections.synchronizedList(new ArrayList<>()))
                    .add((System.nanoTime() - inicio) / 1_000_000);
            if (estado >= 500) {
                errores5xx.incrementAndGet();
            }
            boolean esperado = false;
            for (int e : esperados) {
                esperado |= e == estado;
            }
            if (!esperado) {
                fallas.add(tipo + " -> " + estado);
            }
            return null;
        };
    }

    private static MockHttpServletRequestBuilder json(String ruta, String clave, String cuerpo) {
        return post(ruta).header("Idempotency-Key", clave).contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

    @Test
    void cargaMixtaSinErroresNiDuplicadosYConElSaldoCuadrado() throws Exception {
        when(precios.obtener(anyString(), anyBoolean())).thenAnswer(inv -> new PrecioSimulacion(
                inv.getArgument(0), "NASDAQ", new BigDecimal("100.00"), Instant.now(), false, null, null, true, null));
        List<UUID> inversionistas = new ArrayList<>();
        for (int i = 0; i < INVERSIONISTAS; i++) {
            inversionistas.add(crearInversionista());
        }

        List<Callable<Void>> trabajo = new ArrayList<>();
        for (UUID inv : inversionistas) {
            for (int o = 0; o < ORDENES; o++) {
                String clave = "carga-orden-" + inv + "-" + o;
                String cuerpo = "{\"ticker\":\"AAPL\",\"lado\":\"COMPRA\",\"tipo\":\"MARKET\",\"cantidad\":1}";
                // La misma orden dos veces: simula el reintento de un cliente que no recibió respuesta.
                trabajo.add(llamada("crear orden", inv, json("/api/v1/ordenes", clave, cuerpo), 200, 201));
                trabajo.add(llamada("crear orden", inv, json("/api/v1/ordenes", clave, cuerpo), 200, 201));
            }
            for (int d = 0; d < DEPOSITOS; d++) {
                trabajo.add(llamada("depósito", inv, json("/api/v1/cuenta/depositos", "carga-dep-" + inv + "-" + d,
                        "{\"monto\":" + DEPOSITO + "}"), 201));
            }
            for (int r = 0; r < RETIROS; r++) {
                trabajo.add(llamada("retiro", inv, json("/api/v1/cuenta/retiros", "carga-ret-" + inv + "-" + r,
                        "{\"monto\":" + RETIRO + "}"), 201));
            }
            trabajo.add(llamada("saldo", inv, get("/api/v1/cuenta/saldo"), 200));
            trabajo.add(llamada("portafolio", inv, get("/api/v1/portafolio"), 200));
            trabajo.add(llamada("notificaciones", inv, get("/api/v1/notificaciones"), 200));
            trabajo.add(llamada("catálogo", inv, get("/api/v1/acciones"), 200));
        }
        Collections.shuffle(trabajo);

        ExecutorService hilos = Executors.newFixedThreadPool(HILOS);
        long inicio = System.nanoTime();
        try {
            List<Future<Void>> pendientes = hilos.invokeAll(trabajo);
            for (Future<Void> f : pendientes) {
                f.get();
            }
        } finally {
            hilos.shutdown();
        }
        long duracionMs = (System.nanoTime() - inicio) / 1_000_000;
        String reporte = reporte(trabajo.size(), duracionMs);
        Path salida = Path.of("target", "carga", "resultados.md");
        Files.createDirectories(salida.getParent());
        Files.writeString(salida, reporte, StandardCharsets.UTF_8);
        System.out.println(reporte);

        assertThat(errores5xx.get()).as("respuestas 5xx").isZero();
        assertThat(fallas).as("respuestas inesperadas").isEmpty();
        BigDecimal esperado = SALDO_INICIAL.add(DEPOSITO.multiply(BigDecimal.valueOf(DEPOSITOS)))
                .subtract(RETIRO.multiply(BigDecimal.valueOf(RETIROS)));
        for (UUID inv : inversionistas) {
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM orden o JOIN cuenta_corretaje c ON c.id = o.cuenta_id
                    WHERE c.inversionista_id = ?""", Integer.class, inv)).as("órdenes de " + inv).isEqualTo(ORDENES);
            Map<String, Object> cuenta = jdbc.queryForMap(
                    "SELECT saldo_disponible, saldo_reservado FROM cuenta_corretaje WHERE inversionista_id = ?", inv);
            BigDecimal disponible = (BigDecimal) cuenta.get("saldo_disponible");
            BigDecimal reservado = (BigDecimal) cuenta.get("saldo_reservado");
            assertThat(disponible.signum()).isNotNegative();
            assertThat(disponible.add(reservado)).as("saldo total de " + inv).isEqualByComparingTo(esperado);
        }
        // Umbral holgado para no depender de la máquina; el detalle real queda en el reporte.
        assertThat(percentil(todas(), 95)).as("p95 global en ms").isLessThan(3000);
    }

    private List<Long> todas() {
        List<Long> todas = new ArrayList<>();
        latencias.values().forEach(todas::addAll);
        return todas;
    }

    private static long percentil(List<Long> valores, int p) {
        List<Long> ordenados = new ArrayList<>(valores);
        Collections.sort(ordenados);
        if (ordenados.isEmpty()) {
            return 0;
        }
        int indice = (int) Math.ceil(p / 100.0 * ordenados.size()) - 1;
        return ordenados.get(Math.max(0, indice));
    }

    private String reporte(int solicitudes, long duracionMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Resultados de carga (SCRUM-58)\n\n");
        sb.append("- Inversionistas: ").append(INVERSIONISTAS).append(", hilos: ").append(HILOS).append('\n');
        sb.append("- Solicitudes: ").append(solicitudes).append(" en ").append(duracionMs).append(" ms (")
                .append(duracionMs == 0 ? 0 : solicitudes * 1000L / duracionMs).append(" por segundo)\n");
        sb.append("- Respuestas 5xx: ").append(errores5xx.get()).append(", inesperadas: ").append(fallas.size())
                .append("\n\n");
        sb.append("| Operación | Solicitudes | p50 ms | p95 ms | máx ms |\n|---|---|---|---|---|\n");
        new TreeMap<>(latencias).forEach((tipo, valores) -> sb.append("| ").append(tipo).append(" | ")
                .append(valores.size()).append(" | ").append(percentil(valores, 50)).append(" | ")
                .append(percentil(valores, 95)).append(" | ").append(percentil(valores, 100)).append(" |\n"));
        List<Long> todas = todas();
        sb.append("| **total** | ").append(todas.size()).append(" | ").append(percentil(todas, 50)).append(" | ")
                .append(percentil(todas, 95)).append(" | ").append(percentil(todas, 100)).append(" |\n");
        return sb.toString();
    }
}
