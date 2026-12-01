package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.http.MercadoHttpClient;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ProveedorFailureEventIntegrationTest {
    @Test
    void fallaAbsorbidaDeMercadoEmiteEventoAntesDeDevolverVacioSinFiltrarUrlOCuerpo() throws Exception {
        String canary = "provider-secret-canary";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/quotes", exchange -> {
            byte[] body = ("{\"message\":\"" + canary + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        Logger logger = (Logger) LoggerFactory.getLogger("observability.events");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        String trace = UUID.randomUUID().toString();
        MDC.put("traceId", trace);
        try {
            MercadosProperties config = new MercadosProperties();
            config.getCache().setEnabled(false);
            MercadoHttpClient client = new MercadoHttpClient(new ObjectMapper(), Instant::now, config);
            assertThat(client.getJson("http://127.0.0.1:" + server.getAddress().getPort()
                    + "/quotes?apikey=" + canary, Map.of(), "alpaca_market_data")).isEmpty();
            ILoggingEvent event = appender.list.stream()
                    .filter(e -> "provider.request.failed".equals(e.getMDCPropertyMap().get("event")))
                    .findFirst().orElseThrow();
            assertThat(event.getMDCPropertyMap()).containsEntry("provider", "alpaca_market_data")
                    .containsEntry("operation", "market_data.get")
                    .containsEntry("outcome", "http_503").containsEntry("traceId", trace);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(canary);
            assertThat(event.getMDCPropertyMap().toString()).doesNotContain(canary);
            assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList().toString())
                    .doesNotContain(canary);
        } finally {
            MDC.clear();
            logger.detachAppender(appender);
            appender.stop();
            server.stop(0);
        }
    }
}
