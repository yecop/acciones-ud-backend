package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.webhook.StripeFirmaVerificador;
import org.springframework.beans.factory.ObjectProvider;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.ResultadoEvento;
import co.edu.udistrital.accionesud.suscripciones.application.port.in.ProcesarEventoSuscripcionUseCase;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.ErrorResponseFactory;
import jakarta.servlet.http.HttpServletRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.SafeExceptionDiagnostics;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Avisos de Stripe sobre las suscripciones (SCRUM-54). Público, igual que el de recargas: la
 * autenticidad la da {@code Stripe-Signature}. Responde 2xx a todo aviso válido, también a los
 * repetidos o ignorados; si el procesamiento falla responde 500 y Stripe lo reintenta.
 */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/suscripciones/stripe")
public class StripeSuscripcionesWebhookController {

    private static final Logger log = LoggerFactory.getLogger(StripeSuscripcionesWebhookController.class);

    private final ProcesarEventoSuscripcionUseCase avisos;
    private final Optional<StripeFirmaVerificador> verificador;
    private final ObjectMapper json;
    private final ErrorResponseFactory errores;

    public StripeSuscripcionesWebhookController(ProcesarEventoSuscripcionUseCase avisos,
                                                ObjectProvider<FirmaWebhookSuscripciones> firma,
                                                ObjectMapper json, ErrorResponseFactory errores) {
        this.avisos = avisos;
        this.verificador = Optional.ofNullable(firma.getIfAvailable()).map(FirmaWebhookSuscripciones::verificador);
        this.json = json;
        this.errores = errores;
    }

    @PostMapping("/webhook")
    public ResponseEntity<?> recibir(
            @RequestHeader(name = "Stripe-Signature", required = false) String firma,
            @RequestBody(required = false) byte[] cuerpo,
            HttpServletRequest request) {
        if (verificador.isEmpty()) {
            return error(request, HttpStatus.SERVICE_UNAVAILABLE, "PASARELA_NO_CONFIGURADA",
                    "La suscripción con pasarela de pagos no está habilitada");
        }
        if (!verificador.get().esValida(cuerpo, firma)) {
            ObservabilityEvents.providerFailure("stripe_subscriptions", "webhook.verify", "invalid_signature");
            log.warn("Aviso de suscripción rechazado: firma ausente, inválida o vencida");
            return error(request, HttpStatus.BAD_REQUEST, "FIRMA_INVALIDA",
                    "La firma Stripe-Signature falta, no es válida o está vencida");
        }
        JsonNode evento;
        EventoSuscripcion aviso;
        try {
            evento = json.readTree(cuerpo);
            aviso = StripeEventoSuscripcionTraductor.traducir(evento);
        } catch (IOException | IllegalArgumentException e) {
            ObservabilityEvents.providerFailure("stripe_subscriptions", "webhook.parse", "invalid_response");
            log.warn("Aviso de suscripción firmado pero ilegible; {}", SafeExceptionDiagnostics.typeOnly(e));
            return error(request, HttpStatus.BAD_REQUEST, "SOLICITUD_INVALIDA", "El aviso de Stripe no se pudo leer");
        }
        ResultadoEvento resultado = avisos.procesar(aviso);
        log.info("Aviso de suscripción Stripe procesado: {}", resultado);
        return ResponseEntity.ok(Map.of("recibido", true, "resultado", resultado.name()));
    }

    /** Errores con el contrato global (traceId, ruta, detalles y datos), como el resto de la API. */
    private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String codigo, String mensaje) {
        return ResponseEntity.status(status).body(errores.crear(request, status, codigo, mensaje, List.of(), Map.of()));
    }
}
