package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.pagos;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.out.pagos.StripePasarelaAdapter.Espera;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.out.pagos.StripePasarelaAdapter.Reintentos;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Stripe Checkout en modo {@code subscription} por la API REST, sin SDK (SCRUM-54).
 *
 * <ul>
 *   <li>El precio va en {@code price_data} con {@code recurring[interval]}: no hace falta crear
 *   productos ni precios en el panel de Stripe.</li>
 *   <li>El id local viaja en {@code client_reference_id}, en {@code metadata} de la sesión y en
 *   {@code subscription_data[metadata]}, así las facturas y cambios de la suscripción lo traen.</li>
 *   <li>{@code Idempotency-Key = suscripcion-<id>}: repetir la creación no abre otra sesión.</li>
 *   <li>Mismos reintentos que las recargas (SCRUM-46): conexión caída, 429 y 409 concurrente, con
 *   espera exponencial; nunca un {@code idempotency_error}, un 4xx de la solicitud ni un 5xx.</li>
 * </ul>
 */
public class StripeSuscripcionesAdapter implements PasarelaSuscripcionesPort {

    private static final Logger log = LoggerFactory.getLogger(StripeSuscripcionesAdapter.class);
    static final String PRODUCTO = "Acciones UD Premium";

    private final HttpClient http;
    private final ObjectMapper json;
    private final String baseUrl;
    private final String secretKey;
    private final String urlExito;
    private final String urlCancelacion;
    private final Duration timeout;
    private final Reintentos reintentos;
    private final Espera espera;

    public StripeSuscripcionesAdapter(HttpClient http, ObjectMapper json, String baseUrl, String secretKey,
                                      String urlExito, String urlCancelacion, Duration timeout,
                                      Reintentos reintentos, Espera espera) {
        this.http = Objects.requireNonNull(http);
        this.json = Objects.requireNonNull(json);
        this.baseUrl = quitarBarraFinal(Objects.requireNonNull(baseUrl));
        this.secretKey = Objects.requireNonNull(secretKey);
        this.urlExito = Objects.requireNonNull(urlExito);
        this.urlCancelacion = Objects.requireNonNull(urlCancelacion);
        this.timeout = Objects.requireNonNull(timeout);
        this.reintentos = Objects.requireNonNull(reintentos);
        this.espera = Objects.requireNonNull(espera);
        if (secretKey.isBlank()) {
            throw new IllegalStateException("Falta la clave secreta de Stripe (STRIPE_SECRET_KEY)");
        }
    }

    @Override
    public boolean configurada() {
        return true;
    }

    @Override
    public SesionCheckout crearSesion(SolicitudCheckout s) {
        String id = s.suscripcionId().toString();
        Map<String, String> campos = new LinkedHashMap<>();
        campos.put("mode", "subscription");
        campos.put("client_reference_id", id);
        campos.put("line_items[0][quantity]", "1");
        campos.put("line_items[0][price_data][currency]", s.moneda().toLowerCase(Locale.ROOT));
        campos.put("line_items[0][price_data][unit_amount]",
                Long.toString(s.precio().movePointRight(2).longValueExact()));
        campos.put("line_items[0][price_data][recurring][interval]", s.intervalo());
        campos.put("line_items[0][price_data][product_data][name]", PRODUCTO + " - " + s.nombrePlan());
        campos.put("metadata[suscripcionId]", id);
        campos.put("metadata[inversionistaId]", s.inversionistaId().toString());
        campos.put("subscription_data[metadata][suscripcionId]", id);
        campos.put("subscription_data[metadata][inversionistaId]", s.inversionistaId().toString());
        campos.put("success_url", conParametro(urlExito, "suscripcion", id));
        campos.put("cancel_url", conParametro(urlCancelacion, "suscripcion", id));

        HttpRequest solicitud = base("/v1/checkout/sessions")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Idempotency-Key", "suscripcion-" + id)
                .POST(HttpRequest.BodyPublishers.ofString(formulario(campos)))
                .build();
        return sesion(enviar(solicitud, "crear la sesión de suscripción"));
    }

    /**
     * Vacío solo si Stripe dice que la sesión no existe (404 {@code resource_missing}). Cualquier
     * otro error (sin respuesta, 429, 5xx, clave inválida) se propaga: no saber el estado no es lo
     * mismo que una sesión vencida, y la sesión podría estar pagada.
     */
    @Override
    public Optional<SesionCheckout> consultarSesion(String sesionId) {
        HttpRequest solicitud = base("/v1/checkout/sessions/" + codificar(sesionId)).GET().build();
        try {
            return Optional.of(sesion(enviar(solicitud, "consultar la sesión de suscripción")));
        } catch (YaNoExiste e) {
            log.info("Una sesión consultada ya no existe en Stripe");
            return Optional.empty();
        }
    }

    @Override
    public void expirarSesion(String sesionId) {
        HttpRequest solicitud = base("/v1/checkout/sessions/" + codificar(sesionId) + "/expire")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            enviar(solicitud, "cerrar la sesión de suscripción");
        } catch (PasarelaSuscripcionesNoDisponibleException e) {
            log.warn("No se pudo cerrar una sesión de suscripción en Stripe");
        }
    }

    @Override
    public void cancelarSuscripcion(String proveedorSuscripcionId) {
        HttpRequest solicitud = base("/v1/subscriptions/" + codificar(proveedorSuscripcionId)).DELETE().build();
        try {
            enviar(solicitud, "cancelar la suscripción");
        } catch (YaNoExiste e) {
            // Stripe ya la había terminado (404 resource_missing): no hay nada que cancelar.
            log.info("La suscripción consultada ya no existe en Stripe");
        }
    }

    // ------------------------------------------------------------------ HTTP

    private HttpRequest.Builder base(String ruta) {
        return HttpRequest.newBuilder(URI.create(baseUrl + ruta))
                .timeout(timeout)
                .header("Authorization", "Bearer " + secretKey)
                .header("Accept", "application/json");
    }

    private JsonNode enviar(HttpRequest solicitud, String accion) {
        Duration pausa = reintentos.esperaInicial();
        for (int intento = 0; ; intento++) {
            boolean quedanIntentos = intento < reintentos.maximo();
            HttpResponse<String> respuesta;
            try {
                respuesta = http.send(solicitud, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (IOException e) {
                ObservabilityEvents.providerFailure("stripe_subscriptions", operacion(accion), "connection_error");
                if (quedanIntentos) {
                    log.warn("Stripe no respondió a una operación de suscripción; se reintenta");
                    pausa = esperar(pausa);
                    continue;
                }
                throw new PasarelaSuscripcionesNoDisponibleException("Stripe no respondió a una operación de suscripción");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ObservabilityEvents.providerFailure("stripe_subscriptions", operacion(accion), "interrupted");
                throw new PasarelaSuscripcionesNoDisponibleException("Se interrumpió la llamada a Stripe", e);
            }
            int status = respuesta.statusCode();
            if (status / 100 == 2) {
                try { return leer(respuesta.body()); }
                catch (RuntimeException ex) {
                    ObservabilityEvents.providerFailure("stripe_subscriptions", operacion(accion), "invalid_response");
                    throw ex;
                }
            }
            JsonNode error = errorDe(respuesta.body());
            String tipo = texto(error, "type");
            String requestId = respuesta.headers().firstValue("Request-Id").orElse(null);
            ObservabilityEvents.providerFailure("stripe_subscriptions", operacion(accion), "http_" + status);
            if (!"idempotency_error".equals(tipo) && (status == 429 || status == 409) && quedanIntentos) {
                log.warn("Stripe respondió con error transitorio a una operación de suscripción; se reintenta");
                pausa = esperar(pausa);
                continue;
            }
            if (status == 404 && "resource_missing".equals(texto(error, "code"))) {
                throw new YaNoExiste();
            }
            log.warn("Stripe rechazó una operación de suscripción");
            throw new PasarelaSuscripcionesNoDisponibleException("Stripe rechazó la solicitud (HTTP " + status + ")");
        }
    }

    private String operacion(String accion) {
        if (accion.contains("crear")) return "checkout.create";
        if (accion.contains("consultar")) return "checkout.read";
        if (accion.contains("cancelar")) return "subscription.cancel";
        return "subscription.operation";
    }

    /** 404 {@code resource_missing}: el recurso ya no existe en Stripe. */
    private static final class YaNoExiste extends PasarelaSuscripcionesNoDisponibleException {
        private YaNoExiste() {
            super("El recurso ya no existe en Stripe");
        }
    }

    private Duration esperar(Duration pausa) {
        try {
            espera.dormir(pausa);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PasarelaSuscripcionesNoDisponibleException("Se interrumpió la espera para reintentar", e);
        }
        return pausa.multipliedBy(2);
    }

    private JsonNode leer(String cuerpo) {
        try {
            return json.readTree(cuerpo);
        } catch (IOException e) {
            throw new PasarelaSuscripcionesNoDisponibleException("Stripe devolvió una respuesta ilegible", e);
        }
    }

    private JsonNode errorDe(String cuerpo) {
        try {
            return json.readTree(cuerpo).path("error");
        } catch (IOException | RuntimeException e) {
            return json.missingNode();
        }
    }

    private static SesionCheckout sesion(JsonNode cuerpo) {
        String id = cuerpo.path("id").asText(null);
        if (id == null || id.isBlank()) {
            throw new PasarelaSuscripcionesNoDisponibleException("Stripe no devolvió el id de la sesión");
        }
        EstadoSesion estado = switch (cuerpo.path("status").asText("")) {
            case "open" -> EstadoSesion.ABIERTA;
            case "complete" -> EstadoSesion.COMPLETADA;
            default -> EstadoSesion.VENCIDA;
        };
        String url = estado == EstadoSesion.ABIERTA && cuerpo.path("url").isTextual() ? cuerpo.path("url").asText()
                : null;
        Instant expira = cuerpo.path("expires_at").canConvertToLong()
                ? Instant.ofEpochSecond(cuerpo.path("expires_at").asLong()) : null;
        return new SesionCheckout(id, url, expira, estado);
    }

    private static String texto(JsonNode nodo, String campo) {
        return nodo.path(campo).isTextual() ? nodo.path(campo).asText() : null;
    }

    static String formulario(Map<String, String> campos) {
        return campos.entrySet().stream()
                .map(e -> codificar(e.getKey()) + "=" + codificar(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String codificar(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8);
    }

    private static String conParametro(String url, String nombre, String valor) {
        return url + (url.contains("?") ? "&" : "?") + nombre + "=" + codificar(valor);
    }

    private static String quitarBarraFinal(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
