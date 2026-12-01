package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.edu.udistrital.accionesud.cuenta.domain.exception.PasarelaNoDisponibleException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.ErrorResponseFactory;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class SecretRedactionIntegrationTest {
    @Test
    void providerExceptionNoEscribeMensajeCausaNiStacktraceEnLogORespuesta() throws Exception {
        String canary = "external-provider-secret-canary";
        Logger handlerLogger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        Logger eventLogger = (Logger) LoggerFactory.getLogger("observability.events");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        handlerLogger.addAppender(appender);
        eventLogger.addAppender(appender);
        try {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/payments");
            var response = new GlobalExceptionHandler(new ErrorResponseFactory()).manejarErrorInterno(
                    new PasarelaNoDisponibleException("provider message " + canary,
                            new IllegalStateException("provider cause " + canary)), request);
            String serialized = new ObjectMapper().findAndRegisterModules().writeValueAsString(response.getBody());
            assertThat(serialized).doesNotContain(canary, "provider message", "provider cause");
            assertThat(appender.list).isNotEmpty();
            assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList().toString())
                    .doesNotContain(canary, "provider message", "provider cause");
            assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList().toString())
                    .contains("errorType=co.edu.udistrital.accionesud.cuenta.domain.exception.PasarelaNoDisponibleException")
                    .doesNotContain("stackFrames=[");
            assertThat(appender.list).allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
            assertThat(appender.list).anySatisfy(event -> assertThat(event.getMDCPropertyMap())
                    .containsEntry("event", "provider.request.failed"));
        } finally {
            handlerLogger.detachAppender(appender);
            eventLogger.detachAppender(appender);
            appender.stop();
        }
    }
}
