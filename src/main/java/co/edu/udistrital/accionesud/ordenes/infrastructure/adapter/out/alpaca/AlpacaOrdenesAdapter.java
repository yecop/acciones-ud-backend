package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.SingleFlightPort;
import co.edu.udistrital.accionesud.ordenes.domain.exception.BrokerOrdenesIncertidumbreException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenAlpacaRechazadaException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoPendienteParaEnvioException;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca.RedactorSecretos.ErrorAlpaca;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.ResultadoAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Broker de órdenes de Alpaca sandbox, sin SDK. Implementa {@link BrokerOrdenesPort} sin cambiar
 * sus firmas: {@code client_order_id = solicitud.idCliente()} (el UUID de la orden) en todos los
 * intentos, con el mismo cuerpo byte a byte.
 *
 * <ul>
 *   <li>[C1-CRÍTICO] Un POST por orden por defecto; ante timeout/429/5xx solo GET acotados de
 *   verificación. El reenvío exige flag y ventana de observación.</li>
 *   <li>[C7-CRÍTICO] Todo fallo del GET lanza excepción; {@code Optional.empty()} es solo 404.</li>
 *   <li>[C10-MAYOR] Credenciales solo en headers; nunca en logs, auditoría ni excepciones.</li>
 * </ul>
 */
public class AlpacaOrdenesAdapter implements BrokerOrdenesPort {

    private static final String RUTA_ORDENES = "/v2/orders";
    private static final Duration ESPERA_INICIAL = Duration.ofMillis(500);
    private static final Duration TECHO_RETRY_AFTER = Duration.ofSeconds(2);
    private static final double JITTER_MAXIMO = 0.30;

    /** Se inyecta en pruebas para capturar esperas sin dormir de verdad. */
    @FunctionalInterface
    public interface Espera {
        void dormir(Duration duracion) throws InterruptedException;
    }

    private final HttpClient http;
    private final ObjectMapper json;
    private final AlpacaOrdenesProperties config;
    private final Clock reloj;
    private final Espera espera;
    private final SingleFlightPort singleFlight;
    private final OrdenAlpacaRepositoryPort ordenes;
    private final RegistradorAuditoria auditoria;
    private final Duration timeout;

    /** [C3-CRÍTICO] Solo para decidir si la llamada es la primera (POST) o un duplicado (GET). */
    private final Map<String, Boolean> conocidas = new ConcurrentHashMap<>();
    private final Map<String, EstadoExterno> ultimosEstados = new ConcurrentHashMap<>();
    private final Map<String, String> idsExternos = new ConcurrentHashMap<>();
    private final Map<String, Instant> primerosIntentos = new ConcurrentHashMap<>();

    public AlpacaOrdenesAdapter(HttpClient http, ObjectMapper json, AlpacaOrdenesProperties config,
                                Clock reloj, Espera espera, SingleFlightPort singleFlight,
                                OrdenAlpacaRepositoryPort ordenes, RegistradorAuditoria auditoria) {
        this.http = Objects.requireNonNull(http);
        this.json = Objects.requireNonNull(json);
        this.config = Objects.requireNonNull(config);
        this.reloj = Objects.requireNonNull(reloj);
        this.espera = Objects.requireNonNull(espera);
        this.singleFlight = Objects.requireNonNull(singleFlight);
        this.ordenes = Objects.requireNonNull(ordenes);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.timeout = Duration.ofMillis(config.getTimeoutMs());
    }

    @Override
    public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
        String clientOrderId = solicitud.idCliente();
        if (yaFueEnviada(clientOrderId)) {
            // Request duplicado: se adopta lo que Alpaca ya conoce, sin un segundo POST.
            Optional<OrdenBroker.Respuesta> previa = consultar(clientOrderId);
            if (previa.isPresent()) {
                auditar("ORDEN_ADOPTADA", ResultadoAuditoria.EXITOSO, clientOrderId,
                        Map.of("decision", "adoptar", "clientOrderId", clientOrderId));
                return previa.get();
            }
        }
        return singleFlight.conLock(clientOrderId, () -> enviarBajoLock(solicitud));
    }

    private boolean yaFueEnviada(String clientOrderId) {
        return conocidas.containsKey(clientOrderId)
                || ordenes.intentosEnvio(clientOrderId) > 0
                || ordenes.primerIntentoEn(clientOrderId).isPresent()
                || idsExternos.containsKey(clientOrderId);
    }

    private OrdenBroker.Respuesta enviarBajoLock(OrdenBroker.Solicitud solicitud) {
        String clientOrderId = solicitud.idCliente();
        // [C3-CRÍTICO] Revisión bajo el lock: dos hilos pueden haber pasado el primer chequeo.
        if (yaFueEnviada(clientOrderId)) {
            Optional<OrdenBroker.Respuesta> previa = consultar(clientOrderId);
            if (previa.isPresent()) {
                return previa.get();
            }
            // [C1-CRÍTICO/C7] Sin reenvío incierto habilitado, NUNCA se hace un segundo POST si el
            // proveedor no confirma "no existe" (404). Un 404 ambiguo en este punto se trata como incierto.
            if (!config.isReenvioIncierto()) {
                throw new BrokerOrdenesIncertidumbreException(
                        "Orden ya enviada con resultado incierto; no se reenvía sin confirmación del proveedor");
            }
            int intentoPrevio = ordenes.intentosEnvio(clientOrderId);
            if (!puedeReenviar(clientOrderId, intentoPrevio)) {
                if (intentoPrevio >= config.getMaximoIntentos()) {
                    throw new BrokerOrdenesNoDisponibleException("Proveedor no disponible tras agotar los intentos");
                }
                throw new BrokerOrdenesIncertidumbreException(
                        "Resultado incierto del envío: la orden queda en revisión");
            }
        }
        int intento = registrarIntento(clientOrderId);
        conocidas.put(clientOrderId, Boolean.TRUE);
        String cuerpo = cuerpo(solicitud);
        Duration pausa = ESPERA_INICIAL;

        while (true) {
            ResultadoPost resultado = post(cuerpo, clientOrderId, intento);
            if (resultado.respuesta() != null) {
                return resultado.respuesta();
            }
            if (resultado.rechazo() != null) {
                throw resultado.rechazo();
            }
            if (resultado.ambiguo() || (resultado.error().code() != null
                    && config.esDuplicado(resultado.error().code()))) {
                // [B5] Código no catalogado: se aplica la regla segura (GET y adoptar), nunca RECHAZADA.
                Optional<OrdenBroker.Respuesta> adoptada = adoptar(clientOrderId, intento,
                        resultado.ambiguo() ? "estado-conflicto" : "duplicate");
                if (adoptada.isPresent()) {
                    return adoptada.get();
                }
                throw new BrokerOrdenesIncertidumbreException(
                        "client_order_id duplicado sin orden localizable en el proveedor");
            }
            if (resultado.configuracion()) {
                throw new BrokerOrdenesNoDisponibleException(
                        "Error de configuración de credenciales del proveedor (" + resultado.error().status() + ")");
            }

            // 429/5xx/timeout: resultado incierto. Solo se consulta; nunca se confía en el POST.
            Optional<OrdenBroker.Respuesta> adoptada = verificar(clientOrderId, intento, pausa);
            if (adoptada.isPresent()) {
                return adoptada.get();
            }
            if (resultado.retryAfterDiferido()) {
                auditar("RATE_LIMIT_DIFERIDO", ResultadoAuditoria.FALLIDO, clientOrderId,
                        Map.of("decision", "parar", "clientOrderId", clientOrderId, "intento", String.valueOf(intento)));
                throw new BrokerOrdenesIncertidumbreException("Límite de tasa diferido por el proveedor");
            }
            auditar("INTENTO_ENVIO", ResultadoAuditoria.FALLIDO, clientOrderId,
                    Map.of("decision", "parar", "clientOrderId", clientOrderId,
                            "intento", String.valueOf(intento), "detalle", resultado.error().detalle()));
            if (!puedeReenviar(clientOrderId, intento)) {
                if (config.isReenvioIncierto() && intento >= config.getMaximoIntentos()) {
                    throw new BrokerOrdenesNoDisponibleException("Proveedor no disponible tras agotar los intentos");
                }
                throw new BrokerOrdenesIncertidumbreException(
                        "Resultado incierto del envío: la orden queda en revisión");
            }
            dormir(pausa);
            intento = registrarIntento(clientOrderId);
            pausa = siguiente(pausa);
        }
    }

    private int registrarIntento(String clientOrderId) {
        Instant ahora = reloj.instant();
        // [C8-MAYOR] La primera marca viene de BD: un reinicio no reinicia la ventana de observación.
        Instant primero = ordenes.primerIntentoEn(clientOrderId).orElse(ahora);
        int intento = ordenes.registrarIntento(clientOrderId, ahora);
        if (intento <= 0) {
            throw new OrdenNoPendienteParaEnvioException();
        }
        primerosIntentos.putIfAbsent(clientOrderId, primero);
        if (intento > config.getMaximoIntentos()) {
            auditar("INTENTO_ENVIO", ResultadoAuditoria.FALLIDO, clientOrderId,
                    Map.of("decision", "parar", "clientOrderId", clientOrderId,
                            "intento", String.valueOf(intento), "detalle", "presupuesto agotado"));
        }
        return intento;
    }

    private boolean puedeReenviar(String clientOrderId, int intento) {
        if (!config.isReenvioIncierto() || intento >= config.getMaximoIntentos()) {
            return false;
        }
        Instant primero = primerosIntentos.get(clientOrderId);
        if (primero == null) {
            primero = ordenes.primerIntentoEn(clientOrderId).orElse(reloj.instant());
        }
        // Ventana de observación desde el primer intento (persistido). El presupuesto también cuenta
        // intentos de verificación incierta previos para no sobrepasar el máximo.
        if (reloj.instant().isBefore(primero.plus(Duration.ofSeconds(config.getObservacionInciertoSegundos())))) {
            return false;
        }
        return ordenes.intentosEnvio(clientOrderId) < config.getMaximoIntentos();
    }

    private Optional<OrdenBroker.Respuesta> verificar(String clientOrderId, int intento, Duration pausaInicial) {
        Duration pausa = pausaInicial;
        for (int consulta = 1; consulta <= config.getConsultasVerificacion(); consulta++) {
            Optional<OrdenBroker.Respuesta> respuesta;
            try {
                respuesta = consultar(clientOrderId);
            } catch (BrokerOrdenesNoDisponibleException e) {
                // [C7-CRÍTICO] Un fallo del GET nunca se interpreta como "no existe".
                throw new BrokerOrdenesIncertidumbreException("No se pudo verificar la orden en el proveedor");
            }
            if (respuesta.isPresent()) {
                auditar("INTENTO_ENVIO", ResultadoAuditoria.EXITOSO, clientOrderId,
                        Map.of("decision", "adoptar", "clientOrderId", clientOrderId,
                                "intento", String.valueOf(intento), "consulta", String.valueOf(consulta)));
                ultimosEstados.putIfAbsent(clientOrderId, EstadoExterno.UNKNOWN);
                return respuesta;
            }
            if (consulta < config.getConsultasVerificacion()) {
                dormir(pausa);
                pausa = siguiente(pausa);
            }
        }
        return Optional.empty();
    }

    private Optional<OrdenBroker.Respuesta> adoptar(String clientOrderId, int intento, String motivo) {
        Optional<OrdenBroker.Respuesta> respuesta;
        try {
            respuesta = consultar(clientOrderId);
        } catch (BrokerOrdenesNoDisponibleException e) {
            throw new BrokerOrdenesIncertidumbreException("No se pudo adoptar la orden duplicada");
        }
        if (respuesta.isPresent()) {
            auditar("INTENTO_ENVIO", ResultadoAuditoria.EXITOSO, clientOrderId,
                    Map.of("decision", "adoptar", "clientOrderId", clientOrderId,
                            "intento", String.valueOf(intento), "detalle", motivo));
        } else {
            auditar("INTENTO_ENVIO", ResultadoAuditoria.FALLIDO, clientOrderId,
                    Map.of("decision", "parar", "clientOrderId", clientOrderId,
                            "intento", String.valueOf(intento), "detalle", motivo));
        }
        return respuesta;
    }

    @Override
    public Optional<OrdenBroker.Respuesta> consultar(String idCliente) {
        HttpRequest solicitud = base("/v2/orders:by_client_order_id?client_order_id="
                + URLEncoder.encode(idCliente, StandardCharsets.UTF_8)).GET().build();
        HttpResponse<String> respuesta = enviar(solicitud);
        if (respuesta.statusCode() == 404) {
            return Optional.empty();
        }
        if (respuesta.statusCode() / 100 != 2) {
            ErrorAlpaca error = error(respuesta);
            auditar("ORDEN_CONSULTADA", ResultadoAuditoria.FALLIDO, idCliente,
                    Map.of("detalle", error.detalle(), "clientOrderId", idCliente));
            throw new BrokerOrdenesNoDisponibleException("No se pudo consultar la orden: " + error.detalle());
        }
        OrdenBroker.Respuesta orden = parsear(respuesta.body(), idCliente);
        return Optional.of(orden);
    }

    /**
     * [C17-MAYOR] Cancelación sin reenvío. Un 404 se considera ya cancelada/inexistente; un fallo
     * transitorio/timeout lanza excepción sin marcar CANCELADA.
     */
    @Override
    public OrdenBroker.Respuesta cancelar(String idCliente) {
        String idExterno = idsExternos.get(idCliente);
        if (idExterno == null) {
            idExterno = ordenes.buscarIdExterno(idCliente).orElse(null);
        }
        if (idExterno == null) {
            throw new IllegalArgumentException("El broker no conoce la orden " + idCliente);
        }
        Optional<OrdenBroker.Respuesta> actual = consultar(idCliente);
        if (actual.isPresent() && actual.get().estado().esFinal()) {
            return actual.get();
        }
        // [C17-MAYOR] pending_cancel/stopped ya están en curso de cancelación: no se recancelan.
        EstadoExterno observado = ultimosEstados.get(idCliente);
        if (actual.isPresent() && (observado == EstadoExterno.PENDING_CANCEL
                || observado == EstadoExterno.STOPPED)) {
            return actual.get();
        }
        HttpRequest solicitud = base(RUTA_ORDENES + "/" + URLEncoder.encode(idExterno, StandardCharsets.UTF_8))
                .DELETE().build();
        HttpResponse<String> respuesta = enviar(solicitud);
        int status = respuesta.statusCode();
        if (status == 429 || status >= 500 || status == 0) {
            throw new BrokerOrdenesNoDisponibleException(
                    "No se pudo cancelar la orden: " + error(respuesta).detalle());
        }
        if (status == 401 || status == 403) {
            throw new BrokerOrdenesNoDisponibleException(
                    "No se pudo cancelar la orden: credenciales/configuración inválidas (" + status + ")");
        }
        if (status == 404) {
            return new OrdenBroker.Respuesta(idExterno, idCliente, OrdenBroker.Estado.CANCELADA, 0, null, null);
        }
        if (status != 200 && status != 204) {
            throw new BrokerOrdenesNoDisponibleException(
                    "No se pudo cancelar la orden (" + error(respuesta).detalle() + ")");
        }
        Optional<OrdenBroker.Respuesta> resultado = consultar(idCliente);
        if (resultado.isPresent()) {
            return resultado.get();
        }
        return new OrdenBroker.Respuesta(idExterno, idCliente, OrdenBroker.Estado.CANCELADA, 0, null, null);
    }

    /** [C4-CRÍTICO] Los ids de ejecución vienen siempre del endpoint de fills de Alpaca. */
    public List<OrdenAlpacaRepositoryPort.FillReal> consultarFills(String idExterno) {
        HttpRequest solicitud = base(RUTA_ORDENES + "/" + URLEncoder.encode(idExterno, StandardCharsets.UTF_8)
                + "/fills").GET().build();
        HttpResponse<String> respuesta = enviar(solicitud);
        if (respuesta.statusCode() / 100 != 2) {
            throw new BrokerOrdenesNoDisponibleException("No se pudieron consultar los fills: "
                    + error(respuesta).detalle());
        }
        try {
            JsonNode cuerpo = json.readTree(respuesta.body());
            List<OrdenAlpacaRepositoryPort.FillReal> fills = new ArrayList<>();
            if (cuerpo != null && cuerpo.isArray()) {
                for (JsonNode fill : cuerpo) {
                    String id = texto(fill.get("id"));
                    BigDecimal cantidad = decimal(fill.get("qty"));
                    BigDecimal precio = decimal(fill.get("price"));
                    Instant fecha = texto(fill.get("filled_at")) == null ? reloj.instant()
                            : Instant.parse(texto(fill.get("filled_at")));
                    if (id == null || id.isBlank() || cantidad == null || precio == null
                            || cantidad.signum() <= 0 || precio.signum() <= 0
                            || cantidad.stripTrailingZeros().scale() > 0) {
                        throw new BrokerOrdenesNoDisponibleException(
                                "El proveedor devolvió un fill sin identificador o con importes inválidos");
                    }
                    fills.add(new OrdenAlpacaRepositoryPort.FillReal(id, cantidad.intValueExact(), precio, fecha));
                }
            }
            return List.copyOf(fills);
        } catch (IOException | ArithmeticException | DateTimeParseException e) {
            throw new BrokerOrdenesNoDisponibleException("Respuesta de fills ilegible del proveedor");
        }
    }

    public Optional<EstadoExterno> ultimoEstado(String clientOrderId) {
        return Optional.ofNullable(ultimosEstados.get(clientOrderId));
    }

    // ------------------------------------------------------------------ HTTP

    private HttpRequest.Builder base(String ruta) {
        return HttpRequest.newBuilder(URI.create(quitarBarraFinal(config.getBaseUrl()) + ruta))
                .timeout(timeout)
                .header("APCA-API-KEY-ID", config.getApiKey())
                .header("APCA-API-SECRET-KEY", config.getApiSecret())
                .header("Accept", "application/json");
    }

    private HttpResponse<String> enviar(HttpRequest solicitud) {
        try {
            HttpResponse<String> response = http.send(solicitud, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                ObservabilityEvents.providerFailure("alpaca_orders", "orders.http", "http_" + response.statusCode());
            }
            return response;
        } catch (IOException e) {
            ObservabilityEvents.providerFailure("alpaca_orders", "orders.http", ObservabilityEvents.outcome(e));
            return RespuestaFalla.DE_LA_RED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ObservabilityEvents.providerFailure("alpaca_orders", "orders.http", "interrupted");
            throw new BrokerOrdenesNoDisponibleException("Se interrumpió la llamada al proveedor");
        }
    }

    /** Respuesta sintética para fallos de red/timeout (sin cuerpo, sin secretos). */
    private static final class RespuestaFalla {

        static final HttpResponse<String> DE_LA_RED = new HttpResponse<>() {
            @Override public int statusCode() { return 0; }
            @Override public HttpRequest request() { return HttpRequest.newBuilder(URI.create("http://local.invalid")).build(); }
            @Override public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
            @Override public java.net.http.HttpHeaders headers() {
                return java.net.http.HttpHeaders.of(Map.of(), (nombre, valor) -> true);
            }
            @Override public String body() { return ""; }
            @Override public Optional<javax.net.ssl.SSLSession> sslSession() { return Optional.empty(); }
            @Override public URI uri() { return URI.create("http://local.invalid"); }
            @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }

    private ResultadoPost post(String cuerpo, String clientOrderId, int intento) {
        HttpRequest solicitud = base(RUTA_ORDENES)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(cuerpo, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> respuesta = enviar(solicitud);
        int status = respuesta.statusCode();
        ErrorAlpaca error = error(respuesta);
        if (status / 100 == 2) {
            try {
                return new ResultadoPost(parsear(respuesta.body(), clientOrderId), null, error, false, false, false);
            } catch (BrokerOrdenesNoDisponibleException e) {
                // Conflicto de client_order_id devuelto: se trata como incierto, nunca como rechazo.
                return new ResultadoPost(null, null, error, false, false, false);
            }
        }
        if (status == 429) {
            return new ResultadoPost(null, null, error, false, retryAfterExcede(respuesta), false);
        }
        if (status >= 500 || status == 0) {
            return new ResultadoPost(null, null, error, false, false, false);
        }
        boolean duplicado = config.esDuplicado(error.code());
        boolean rechazoValidacion = status == 422 && config.esRechazoValidacion(error.code());
        // [B5] 409 y 422 no catalogados son inciertos: GET y, si no aparece, EN_REVISION.
        boolean ambiguo = status == 409 || (status == 422 && !duplicado && !rechazoValidacion);
        if (duplicado || ambiguo) {
            return new ResultadoPost(null, null, error, false, false, true);
        }
        if (status == 401 || status == 403) {
            return new ResultadoPost(null, null, error, true, false, false);
        }
        OrdenAlpacaRechazadaException rechazo = new OrdenAlpacaRechazadaException(error.detalle());
        auditar("ORDEN_RECHAZADA", ResultadoAuditoria.RECHAZADO, clientOrderId,
                Map.of("clientOrderId", clientOrderId, "intento", String.valueOf(intento), "detalle", error.detalle()));
        return new ResultadoPost(null, rechazo, error, false, false, false);
    }

    private record ResultadoPost(OrdenBroker.Respuesta respuesta,
                                 OrdenAlpacaRechazadaException rechazo,
                                 ErrorAlpaca error,
                                 boolean configuracion,
                                 boolean retryAfterDiferido,
                                 boolean ambiguo) {
    }

    private OrdenBroker.Respuesta parsear(String cuerpo, String clientOrderId) {
        try {
            JsonNode nodo = json.readTree(cuerpo == null ? "" : cuerpo);
            if (nodo == null || !nodo.isObject()) {
                ultimosEstados.put(clientOrderId, EstadoExterno.UNKNOWN);
                return new OrdenBroker.Respuesta(null, clientOrderId, OrdenBroker.Estado.ACEPTADA, 0, null, null);
            }
            String id = texto(nodo.get("id"));
            String devuelto = texto(nodo.get("client_order_id"));
            if (devuelto != null && !devuelto.isBlank() && !clientOrderId.equals(devuelto)) {
                auditar("ID_EXTERNO_EN_CONFLICTO", ResultadoAuditoria.FALLIDO, clientOrderId,
                        Map.of("clientOrderId", clientOrderId, "detalle", "client_order_id distinto al enviado"));
                throw new BrokerOrdenesNoDisponibleException("ID_EXTERNO_EN_CONFLICTO");
            }
            EstadoExterno externo = EstadoExterno.desde(texto(nodo.get("status")));
            ultimosEstados.put(clientOrderId, externo);
            if (id != null && !id.isBlank()) {
                idsExternos.put(clientOrderId, id);
            }
            BigDecimal cantidad = decimal(nodo.get("filled_qty"));
            if (cantidad == null || cantidad.signum() < 0 || cantidad.stripTrailingZeros().scale() > 0) {
                cantidad = BigDecimal.ZERO;
                if (externo.tieneEjecucion()) {
                    externo = EstadoExterno.UNKNOWN;
                    ultimosEstados.put(clientOrderId, externo);
                }
            }
            BigDecimal precio = decimal(nodo.get("filled_avg_price"));
            if (precio == null || precio.signum() <= 0) {
                precio = null;
            }
            String motivo = externo == EstadoExterno.REJECTED
                    ? RedactorSecretos.redactar(texto(nodo.get("reject_reason"))) : null;
            return new OrdenBroker.Respuesta(id, clientOrderId, externo.estadoBroker(),
                    cantidad.intValue(), precio, motivo);
        } catch (IOException e) {
            ultimosEstados.put(clientOrderId, EstadoExterno.UNKNOWN);
            return new OrdenBroker.Respuesta(null, clientOrderId, OrdenBroker.Estado.ACEPTADA, 0, null, null);
        }
    }

    private ErrorAlpaca error(HttpResponse<String> respuesta) {
        String requestId = respuesta.headers().firstValue("x-request-id").orElse(null);
        if (requestId == null) {
            requestId = respuesta.headers().firstValue("apca-request-id").orElse(null);
        }
        return ErrorAlpaca.de(json, respuesta.statusCode(), respuesta.body(), requestId);
    }

    private boolean retryAfterExcede(HttpResponse<String> respuesta) {
        String valor = respuesta.headers().firstValue("Retry-After").orElse(null);
        if (valor == null || valor.isBlank()) {
            return false;
        }
        try {
            Duration espera = Duration.ofSeconds(Long.parseLong(valor.trim()));
            return espera.compareTo(TECHO_RETRY_AFTER) > 0;
        } catch (NumberFormatException e) {
            try {
                Instant fecha = Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(valor.trim()));
                return Duration.between(reloj.instant(), fecha).compareTo(TECHO_RETRY_AFTER) > 0;
            } catch (RuntimeException ex) {
                return false;
            }
        }
    }

    private void dormir(Duration duracion) {
        try {
            espera.dormir(duracion);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BrokerOrdenesNoDisponibleException("Se interrumpió la espera para reintentar");
        }
    }

    private Duration siguiente(Duration base) {
        Duration doble = base.multipliedBy(2);
        long milis = (long) (doble.toMillis() * (1 + ThreadLocalRandom.current().nextDouble(0, JITTER_MAXIMO)));
        return Duration.ofMillis(milis);
    }

    private void auditar(String accion, ResultadoAuditoria resultado, String clientOrderId,
                         Map<String, String> detalle) {
        Map<String, String> datos = new LinkedHashMap<>(detalle);
        datos.putIfAbsent("clientOrderId", clientOrderId);
        auditoria.registrar(null, accion, "ORDEN", clientOrderId, resultado, datos);
    }

    // ------------------------------------------------------------------ cuerpo HTTP ([C15-MAYOR])

    String cuerpo(OrdenBroker.Solicitud s) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("client_order_id", s.idCliente());
        cuerpo.put("symbol", s.ticker().toUpperCase(Locale.ROOT));
        cuerpo.put("qty", s.cantidad());
        cuerpo.put("side", s.lado() == OrdenBroker.Lado.COMPRA ? "buy" : "sell");
        // Alpaca no tiene tipo "take_profit": tomar ganancia a un precio es una orden límite en ese precio.
        cuerpo.put("type", switch (s.tipo()) {
            case MARKET -> "market";
            case LIMIT, TAKE_PROFIT -> "limit";
            case STOP_LOSS -> "stop";
        });
        cuerpo.put("time_in_force", "day");
        if (s.tipo() == OrdenBroker.Tipo.LIMIT && s.precioLimite() != null) {
            cuerpo.put("limit_price", s.precioLimite().toPlainString());
        }
        if (s.tipo() == OrdenBroker.Tipo.TAKE_PROFIT && s.precioStop() != null) {
            cuerpo.put("limit_price", s.precioStop().toPlainString());
        }
        if (s.tipo() == OrdenBroker.Tipo.STOP_LOSS && s.precioStop() != null) {
            cuerpo.put("stop_price", s.precioStop().toPlainString());
        }
        try {
            return json.writeValueAsString(cuerpo);
        } catch (Exception e) {
            throw new BrokerOrdenesNoDisponibleException("No se pudo construir la solicitud al proveedor");
        }
    }

    private static String texto(JsonNode nodo) {
        return nodo != null && nodo.isTextual() ? nodo.asText() : null;
    }

    private static BigDecimal decimal(JsonNode nodo) {
        if (nodo == null) {
            return null;
        }
        if (nodo.isNumber()) {
            return nodo.decimalValue();
        }
        String valor = texto(nodo);
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(valor);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String quitarBarraFinal(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
