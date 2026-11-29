package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.webhook.StripeFirmaVerificador;
import org.springframework.beans.factory.ObjectProvider;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.ResultadoEvento;
import co.edu.udistrital.accionesud.suscripciones.application.port.in.ProcesarEventoSuscripcionUseCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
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

    public StripeSuscripcionesWebhookController(ProcesarEventoSuscripcionUseCase avisos,
                                                ObjectProvider<FirmaWebhookSuscripciones> firma,
                                                ObjectMapper json) {
        this.avisos = avisos;
        this.verificador = Optional.ofNullable(firma.getIfAvailable()).map(FirmaWebhookSuscripciones::verificador);
        this.json = json;
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> recibir(
            @RequestHeader(name = "Stripe-Signature", required = false) String firma,
            @RequestBody(required = false) byte[] cuerpo) {
        if (verificador.isEmpty()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("codigo", "PASARELA_NO_CONFIGURADA"));
        }
        if (!verificador.get().esValida(cuerpo, firma)) {
            log.warn("Aviso de suscripción rechazado: firma ausente, inválida o vencida");
            return ResponseEntity.badRequest().body(Map.of("codigo", "FIRMA_INVALIDA"));
        }
        JsonNode evento;
        EventoSuscripcion aviso;
        try {
            evento = json.readTree(cuerpo);
            aviso = StripeEventoSuscripcionTraductor.traducir(evento);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Aviso de suscripción con firma válida pero ilegible: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("codigo", "SOLICITUD_INVALIDA"));
        }
        ResultadoEvento resultado = avisos.procesar(aviso);
        log.info("Aviso de Stripe {} ({}) → {}", aviso.eventoId(), evento.path("type").asText(), resultado);
        return ResponseEntity.ok(Map.of("recibido", true, "resultado", resultado.name()));
    }
}
