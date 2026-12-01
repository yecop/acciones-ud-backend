package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota.LimitadorCuotaTokenBucketAdapter;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class CuotaExhaustionEventIntegrationTest {
    @Test
    void limitaEventosDeAlarmaAUnEventoPorProveedorCadaDiezSegundos() {
        Logger logger = (Logger) LoggerFactory.getLogger("observability.events");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Logger quotaLogger = (Logger) LoggerFactory.getLogger(LimitadorCuotaTokenBucketAdapter.class);
        ListAppender<ILoggingEvent> quotaAppender = new ListAppender<>();
        quotaAppender.start();
        quotaLogger.addAppender(quotaAppender);
        MDC.put("traceId", UUID.randomUUID().toString());
        try {
            List.of("ALPACA", "ALPHA_VANTAGE", "FINNHUB", "POLYGON").forEach(provider -> {
                AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
                RelojPort clock = now::get;
                var limit = new LimitadorCuotaTokenBucketAdapter(provider,
                        List.of(LimitadorCuotaTokenBucketAdapter.Limite.porMinuto(1)), 100, clock);
                assertThat(limit.intentarConsumir()).isTrue();
                assertThat(limit.intentarConsumir()).isFalse();
                assertThat(limit.intentarConsumir()).isFalse();
                assertThat(limit.intentarConsumir()).isFalse();
                assertThat(limit.estadisticas().alarmasEmitidas()).isEqualTo(1);
                now.set(now.get().plusSeconds(10));
                assertThat(limit.intentarConsumir()).isFalse();
                assertThat(limit.estadisticas().alarmasEmitidas()).isEqualTo(2);
            });
            List<ILoggingEvent> alerts = appender.list.stream()
                    .filter(e -> "provider.quota.exhausted".equals(e.getMDCPropertyMap().get("event"))).toList();
            assertThat(alerts).hasSize(8);
            assertThat(alerts).extracting(e -> e.getMDCPropertyMap().get("provider"))
                    .containsExactlyInAnyOrder("alpaca", "alpaca", "alpha_vantage", "alpha_vantage",
                            "finnhub", "finnhub", "polygon", "polygon");
            List<ILoggingEvent> quotaAlarms = quotaAppender.list.stream()
                    .filter(event -> event.getFormattedMessage().contains("ALARMA_CUOTA_")).toList();
            assertThat(quotaAlarms).hasSize(8)
                    .allSatisfy(event -> assertThat(event.getFormattedMessage()).contains("ALARMA_CUOTA_"));
            LoggerContext jsonContext = new LoggerContext();
            try {
                String xml = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/logback-spring.xml"))
                        .replaceFirst("<springProperty[^>]*name=\"APP_NAME\"[^>]*/>",
                                "<property name=\"APP_NAME\" value=\"acciones-ud-backend\"/>")
                        .replaceFirst("<springProperty[^>]*name=\"APP_ENVIRONMENT\"[^>]*/>",
                                "<property name=\"APP_ENVIRONMENT\" value=\"test\"/>");
                JoranConfigurator configurator = new JoranConfigurator();
                configurator.setContext(jsonContext);
                configurator.doConfigure(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
                LoggerContext loggerContext = jsonContext;
                ConsoleAppender<ILoggingEvent> console = (ConsoleAppender<ILoggingEvent>)
                        loggerContext.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).getAppender("CONSOLE");
                ObjectMapper strictJson = new ObjectMapper(JsonFactory.builder()
                        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build());
                for (ILoggingEvent event : alerts) {
                    String jsonText = new String(console.getEncoder().encode(event), StandardCharsets.UTF_8);
                    var json = strictJson.readTree(jsonText);
                    assertThat(json.path("timestamp").asText()).isNotBlank();
                    assertThat(json.path("environment").asText()).isEqualTo("test");
                    assertThat(json.path("event").asText()).isEqualTo("provider.quota.exhausted");
                    assertThat(json.path("traceId").asText()).isNotBlank();
                }
            } catch (Exception e) {
                throw new AssertionError("No se pudo serializar el evento de cuota con el encoder configurado", e);
            } finally {
                jsonContext.stop();
            }
            alerts.forEach(event -> {
                assertThat(event.getMDCPropertyMap()).containsEntry("operation", "market_data.request")
                        .containsEntry("outcome", "rejected").containsKey("traceId");
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            MDC.clear();
            logger.detachAppender(appender);
            appender.stop();
            quotaLogger.detachAppender(quotaAppender);
            quotaAppender.stop();
        }
    }
}
