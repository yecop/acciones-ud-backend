package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.joran.JoranConfigurator;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObservabilityProfileConfigurationTest {
    @Test
    void admiteLosCuatroEntornosYExigeCoherenciaConPerfilesDesplegados() {
        for (String profile : new String[]{"dev", "staging", "prod", "test"}) {
            MockEnvironment spring = new MockEnvironment();
            spring.setActiveProfiles(profile);
            assertThatCode(() -> new ObservabilityEnvironmentValidator(profile, spring)).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> new ObservabilityEnvironmentValidator("", new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
        MockEnvironment staging = new MockEnvironment();
        staging.setActiveProfiles("staging");
        assertThatThrownBy(() -> new ObservabilityEnvironmentValidator("prod", staging))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void configuracionEmiteSoloAConsolaConEncoderJSONEnTodosLosPerfiles() throws Exception {
        String logback = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/logback-spring.xml"));
        assertThat(logback).contains("LogstashEncoder", "ConsoleAppender", "APP_ENVIRONMENT", "APP_NAME")
                .doesNotContain("FileAppender", "springProfile", "<file>");
    }

    @Test
    void encoderSerializaUnEventoJSONUnicoConEnvironmentPorPerfil() throws Exception {
        String template = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/logback-spring.xml"));
        ObjectMapper strictJson = new ObjectMapper(JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build());
        for (String environment : new String[]{"dev", "staging", "prod", "test"}) {
            String xml = template
                    .replaceFirst("<springProperty[^>]*name=\"APP_NAME\"[^>]*/>",
                            "<property name=\"APP_NAME\" value=\"acciones-ud-backend\"/>")
                    .replaceFirst("<springProperty[^>]*name=\"APP_ENVIRONMENT\"[^>]*/>",
                            "<property name=\"APP_ENVIRONMENT\" value=\"" + environment + "\"/>");
            LoggerContext context = new LoggerContext();
            try {
                JoranConfigurator configurator = new JoranConfigurator();
                configurator.setContext(context);
                configurator.doConfigure(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                Logger root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
                @SuppressWarnings("unchecked")
                ConsoleAppender<ch.qos.logback.classic.spi.ILoggingEvent> console =
                        (ConsoleAppender<ch.qos.logback.classic.spi.ILoggingEvent>) root.getAppender("CONSOLE");
                assertThat(console).isNotNull();
                LoggingEvent event = new LoggingEvent("test", context.getLogger("observability.events"), Level.WARN,
                        "provider.request.failed", null, null);
                String traceId = java.util.UUID.randomUUID().toString();
                event.setMDCPropertyMap(java.util.Map.of("traceId", traceId, "event", "provider.request.failed",
                        "operation", "market_data.get", "outcome", "http_503"));
                String serialized = new String(console.getEncoder().encode(event), java.nio.charset.StandardCharsets.UTF_8);
                var json = strictJson.readTree(serialized);
                assertThat(json.path("timestamp").asText()).isNotBlank();
                assertThat(json.path("application").asText()).isEqualTo("acciones-ud-backend");
                assertThat(json.path("environment").asText()).isEqualTo(environment);
                assertThat(json.path("traceId").asText()).isEqualTo(traceId);
                assertThat(json.path("event").asText()).isEqualTo("provider.request.failed");
                assertThat(json.path("logger").asText()).isEqualTo("observability.events");
                assertThat(json.has("@timestamp")).isFalse();
            } finally {
                context.stop();
            }
        }
    }
}
