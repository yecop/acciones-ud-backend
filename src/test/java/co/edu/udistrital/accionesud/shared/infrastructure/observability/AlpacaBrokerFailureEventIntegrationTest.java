package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.edu.udistrital.accionesud.auth.application.dto.SolicitudAlta;
import co.edu.udistrital.accionesud.auth.domain.exception.BrokerNoDisponibleException;
import co.edu.udistrital.accionesud.auth.infrastructure.adapter.out.broker.AlpacaBrokerAdapter;
import co.edu.udistrital.accionesud.auth.infrastructure.config.AuthProperties;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlpacaBrokerFailureEventIntegrationTest {
    private static final WireMockServer alpaca = new WireMockServer(options().dynamicPort());

    @BeforeAll static void iniciar() { alpaca.start(); }
    @AfterAll static void detener() { alpaca.stop(); }

    @Test
    void errorHttpDeBrokerEmiteEventoSeguroAntesDeMarcarAltaPendiente() {
        String canary = "alpaca-broker-secret-canary";
        String key = canary + "-key";
        String secret = canary + "-secret";
        alpaca.stubFor(post(urlEqualTo("/v1/accounts")).willReturn(aResponse().withStatus(503)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"message\":\"" + canary + "\"}")));
        AuthProperties.Alpaca config = new AuthProperties.Alpaca();
        config.setBaseUrl(alpaca.baseUrl());
        config.setApiKey(key);
        config.setApiSecret(secret);
        AlpacaBrokerAdapter adapter = new AlpacaBrokerAdapter(RestClient.builder().baseUrl(alpaca.baseUrl()).build(), config);

        Logger logger = (Logger) LoggerFactory.getLogger("observability.events");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        String traceId = UUID.randomUUID().toString();
        MDC.put("traceId", traceId);
        try {
            assertThatThrownBy(() -> adapter.crearCuenta(new SolicitudAlta(UUID.randomUUID(), "Ada", "Lovelace",
                    "ada@example.test", "5550100", LocalDate.of(1815, 12, 10))))
                    .isInstanceOf(BrokerNoDisponibleException.class)
                    .hasMessageContaining("503").hasMessageNotContaining(canary)
                    .hasMessageNotContaining(key).hasMessageNotContaining(secret)
                    .hasNoCause();
            ILoggingEvent event = appender.list.stream()
                    .filter(log -> "provider.request.failed".equals(log.getMDCPropertyMap().get("event")))
                    .findFirst().orElseThrow();
            assertThat(event.getMDCPropertyMap()).containsEntry("provider", "alpaca_broker")
                    .containsEntry("operation", "account.create").containsEntry("outcome", "http_503")
                    .containsEntry("traceId", traceId);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(canary, key, secret);
            assertThat(event.getMDCPropertyMap().toString()).doesNotContain(canary, key, secret);
        } finally {
            MDC.clear();
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
