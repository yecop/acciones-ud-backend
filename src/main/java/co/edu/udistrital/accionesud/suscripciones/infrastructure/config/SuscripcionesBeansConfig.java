package co.edu.udistrital.accionesud.suscripciones.infrastructure.config;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.webhook.StripeFirmaVerificador;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.out.pagos.StripePasarelaAdapter.Reintentos;
import co.edu.udistrital.accionesud.cuenta.infrastructure.config.PagosProperties;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoPremiumPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort;
import co.edu.udistrital.accionesud.suscripciones.application.service.SuscripcionesService;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook.FirmaWebhookSuscripciones;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.pagos.PasarelaSuscripcionesDeshabilitadaAdapter;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.pagos.StripeSuscripcionesAdapter;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.persistence.AccesoPremiumJdbcAdapter;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.persistence.SuscripcionesJdbcAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

/**
 * Wiring de suscripciones (SCRUM-54). Necesita base de datos, así que no se crea en el perfil
 * {@code test}.
 *
 * <ul>
 *   <li>Stripe se activa con el mismo interruptor y las mismas claves de las recargas
 *   ({@code accionesud.integraciones.pagos=stripe}, {@code STRIPE_SECRET_KEY}).</li>
 *   <li>El webhook de suscripciones es otro endpoint de Stripe, con su propio secreto
 *   ({@code STRIPE_WEBHOOK_SECRET_SUSCRIPCIONES}); si no se define se usa el de las recargas, que
 *   es lo que pasa con {@code stripe listen} en local.</li>
 *   <li>{@code accionesud.integraciones.premium=jdbc} hace que las funciones premium consulten la
 *   tabla {@code suscripcion}.</li>
 * </ul>
 */
@Configuration
@Profile("!test")
public class SuscripcionesBeansConfig {

    private static final Logger log = LoggerFactory.getLogger(SuscripcionesBeansConfig.class);
    private static final String PAGOS_STRIPE = "'${accionesud.integraciones.pagos:deshabilitado}' == 'stripe'";

    @Bean
    @ConditionalOnExpression(PAGOS_STRIPE)
    public PasarelaSuscripcionesPort pasarelaSuscripcionesStripe(
            PagosProperties properties, ObjectMapper json,
            @Value("${accionesud.suscripciones.url-exito:http://localhost:5173/premium?pago=exito}") String urlExito,
            @Value("${accionesud.suscripciones.url-cancelacion:http://localhost:5173/premium?pago=cancelado}")
            String urlCancelacion) {
        PagosProperties.Stripe stripe = properties.getStripe();
        Duration timeout = Duration.ofSeconds(stripe.getTimeoutSegundos());
        log.info("Suscripciones premium con Stripe ({})", stripe.getBaseUrl());
        return new StripeSuscripcionesAdapter(HttpClient.newBuilder().connectTimeout(timeout).build(), json,
                stripe.getBaseUrl(), stripe.getSecretKey(), urlExito, urlCancelacion, timeout,
                Reintentos.POR_DEFECTO, d -> Thread.sleep(d.toMillis()));
    }

    @Bean
    @ConditionalOnExpression("!(" + PAGOS_STRIPE + ")")
    public PasarelaSuscripcionesPort pasarelaSuscripcionesDeshabilitada() {
        log.info("Suscripciones premium sin pasarela (accionesud.integraciones.pagos != stripe)");
        return new PasarelaSuscripcionesDeshabilitadaAdapter();
    }

    @Bean
    @ConditionalOnExpression(PAGOS_STRIPE)
    public FirmaWebhookSuscripciones firmaWebhookSuscripciones(
            PagosProperties properties,
            @Value("${accionesud.suscripciones.webhook-secret:}") String secretoPropio) {
        PagosProperties.Stripe stripe = properties.getStripe();
        String secreto = secretoPropio.isBlank() ? stripe.getWebhookSecret() : secretoPropio;
        return new FirmaWebhookSuscripciones(new StripeFirmaVerificador(secreto, Clock.systemUTC(),
                Duration.ofSeconds(stripe.getToleranciaFirmaSegundos())));
    }

    @Bean
    public SuscripcionesService suscripcionesService(JdbcTemplate jdbc, PasarelaSuscripcionesPort pasarela,
                                                     TransaccionPort transaccion, RegistradorAuditoria auditoria,
                                                     PublicadorEventosPort eventos) {
        return new SuscripcionesService(new SuscripcionesJdbcAdapter(jdbc), pasarela, transaccion, auditoria,
                eventos, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(prefix = "accionesud.integraciones", name = "premium", havingValue = "jdbc")
    public AccesoPremiumPort accesoPremiumJdbc(JdbcTemplate jdbc) {
        return new AccesoPremiumJdbcAdapter(jdbc);
    }
}
