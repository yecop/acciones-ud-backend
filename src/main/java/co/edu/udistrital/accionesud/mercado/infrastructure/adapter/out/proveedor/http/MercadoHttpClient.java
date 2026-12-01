package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.http;

import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente HTTP ligero y reutilizable para consultar las APIs de proveedores de
 * datos de mercado. Usa el {@link HttpClient} del JDK (sin dependencias extra) y
 * Jackson (ya disponible en Spring Boot) para parsear las respuestas JSON.
 *
 * <p>Incorpora una caché en memoria con TTL configurable para no exceder los
 * límites de los planes gratuitos (rate limits) ni golpear las APIs en cada
 * request del widget. El TTL se controla con el {@link RelojPort}, lo que permite
 * verificar la expiración de forma determinista en pruebas.</p>
 *
 * <p>Toda la comunicación es tolerante a fallos: cualquier error (timeout, código
 * no 2xx, JSON inválido) se traduce en un {@link Optional#empty()} para que la capa
 * superior pueda aplicar su estrategia de respaldo o delegar al cálculo por horario.</p>
 */
@Component
public class MercadoHttpClient {

    private static final Logger log = LoggerFactory.getLogger(MercadoHttpClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final RelojPort reloj;
    private final MercadosProperties.Cache cacheConfig;
    private final ConcurrentHashMap<String, Entrada> cache = new ConcurrentHashMap<>();

    public MercadoHttpClient(ObjectMapper objectMapper,
                             RelojPort reloj,
                             MercadosProperties properties) {
        this.objectMapper = objectMapper;
        this.reloj = reloj;
        this.cacheConfig = properties.getCache();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .build();
    }

    /**
     * Ejecuta un GET y devuelve el cuerpo como árbol JSON, usando la caché con TTL.
     *
     * @param url       URL completa a consultar (actúa como clave de caché).
     * @param cabeceras cabeceras HTTP (puede estar vacío).
     * @return el JSON parseado, o vacío si la consulta falla.
     */
    public Optional<JsonNode> getJson(String url, Map<String, String> cabeceras) {
        return getJson(url, cabeceras, proveedor(url));
    }

    public Optional<JsonNode> getJson(String url, Map<String, String> cabeceras, String proveedor) {
        if (cacheConfig.isEnabled()) {
            Optional<JsonNode> enCache = leerDeCache(url);
            if (enCache.isPresent()) {
                log.debug("Cache HIT de proveedor de mercado");
                return enCache;
            }
        }

        Optional<JsonNode> respuesta = ejecutarGet(url, cabeceras, proveedor);
        if (cacheConfig.isEnabled() && respuesta.isPresent()) {
            guardarEnCache(url, respuesta.get());
        }
        return respuesta;
    }

    /**
     * Ejecuta un GET SIN pasar por la caché TTL de este cliente. Lo usa el servicio de
     * cotizaciones (SCRUM-24), que tiene su propia caché por ticker y su propio
     * limitador de cuota, y necesita datos frescos en cada ciclo de 5 s.
     *
     * @return el JSON parseado, o vacío si la consulta falla (el motivo queda en el log).
     */
    public Optional<JsonNode> getJsonSinCache(String url, Map<String, String> cabeceras) {
        return getJsonSinCache(url, cabeceras, proveedor(url));
    }

    public Optional<JsonNode> getJsonSinCache(String url, Map<String, String> cabeceras, String proveedor) {
        return ejecutarGet(url, cabeceras, proveedor);
    }

    /** Invalida toda la caché (útil para pruebas o refresco manual). */
    public void limpiarCache() {
        cache.clear();
    }

    private Optional<JsonNode> leerDeCache(String url) {
        Entrada entrada = cache.get(url);
        if (entrada == null) {
            return Optional.empty();
        }
        if (reloj.ahora().isAfter(entrada.expiraEn())) {
            cache.remove(url, entrada);
            return Optional.empty();
        }
        return Optional.of(entrada.valor());
    }

    private void guardarEnCache(String url, JsonNode valor) {
        Instant expiraEn = reloj.ahora().plusSeconds(cacheConfig.getTtlSegundos());
        cache.put(url, new Entrada(valor, expiraEn));
    }

    private Optional<JsonNode> ejecutarGet(String url, Map<String, String> cabeceras, String proveedor) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Accept", "application/json")
                    .GET();
            cabeceras.forEach(builder::header);

            HttpResponse<String> respuesta =
                    httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());

            if (respuesta.statusCode() / 100 != 2) {
                ObservabilityEvents.providerFailure(proveedor, "market_data.get", "http_" + respuesta.statusCode());
                return Optional.empty();
            }
            JsonNode body = objectMapper.readTree(respuesta.body());
            if (body == null || body.isMissingNode() || body.isNull()) {
                ObservabilityEvents.providerFailure(proveedor, "market_data.get", "invalid_response");
                return Optional.empty();
            }
            return Optional.of(body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ObservabilityEvents.providerFailure(proveedor, "market_data.get", "interrupted");
            return Optional.empty();
        } catch (Exception e) {
            String outcome = e instanceof java.net.http.HttpTimeoutException ? "timeout"
                    : e instanceof com.fasterxml.jackson.core.JsonProcessingException ? "invalid_response" : "connection_error";
            ObservabilityEvents.providerFailure(proveedor, "market_data.get", outcome);
            return Optional.empty();
        }
    }

    /**
     * Oculta el valor de los parámetros sensibles (claves de API) en una URL (o en cualquier
     * texto que la contenga, como el mensaje de una excepción) antes de registrarla en el log. Los proveedores de mercado pasan su credencial en el query
     * string ({@code access_key}, {@code apikey}, {@code token}...); registrarla en claro
     * filtraría el secreto a los logs. Cada valor sensible se reemplaza por {@code ***}.
     *
     * <p>Es {@code static} y sin estado para poder probarse de forma aislada.</p>
     */
    static String redactar(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        // Reemplaza "<param>=<valor>" por "<param>=***" para los parámetros sensibles,
        // sin importar mayúsculas/minúsculas ni su posición en el query string. El límite de
        // palabra evita tocar parámetros que solo terminan en "key" (p. ej. "monkey=").
        return url.replaceAll("(?i)\\b(access_key|api_key|apikey|token|key)=[^&\\s]*", "$1=***");
    }

    private String proveedor(String url) {
        String host;
        try { host = URI.create(url).getHost(); } catch (RuntimeException ex) { return "unknown"; }
        if (host == null) return "unknown";
        String normalized = host.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("alpaca")) return "alpaca_market_data";
        if (normalized.contains("alphavantage")) return "alpha_vantage";
        if (normalized.contains("finnhub")) return "finnhub";
        if (normalized.contains("polygon")) return "polygon";
        if (normalized.contains("marketstack")) return "marketstack";
        return "unknown";
    }

    /** Entrada de caché: valor JSON y su instante de expiración. */
    private record Entrada(JsonNode valor, Instant expiraEn) {
    }
}
