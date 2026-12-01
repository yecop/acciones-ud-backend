package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.http;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica que {@link MercadoHttpClient#redactar(String)} oculte las credenciales de API que los
 * proveedores pasan en el query string, para que nunca se filtren a los logs (observación del
 * revisor: Marketstack, Alpha Vantage y Polygon ponen la clave en la URL).
 */
@DisplayName("MercadoHttpClient.redactar - no expone claves en logs")
class MercadoHttpClientRedaccionTest {

    @Test
    @DisplayName("oculta access_key de Marketstack")
    void ocultaAccessKeyMarketstack() {
        String url = "https://api.marketstack.com/v1/eod/latest?access_key=SECRETO123&symbols=SHEL.XLON";
        String redactada = MercadoHttpClient.redactar(url);
        assertThat(redactada).doesNotContain("SECRETO123");
        assertThat(redactada).contains("access_key=***");
        assertThat(redactada).contains("symbols=SHEL.XLON");
    }

    @ParameterizedTest(name = "oculta la clave en: {0}")
    @ValueSource(strings = {
            "https://www.alphavantage.co/query?function=GLOBAL_QUOTE&symbol=BP.LON&apikey=MISECRETO",
            "https://finnhub.io/api/v1/quote?symbol=6758.T&token=MISECRETO",
            "https://api.polygon.io/v1/marketstatus/now?apiKey=MISECRETO",
            "https://api.marketstack.com/v1/eod/latest?symbols=AAPL&access_key=MISECRETO"
    })
    @DisplayName("oculta apikey/token/apiKey/access_key de cualquier proveedor")
    void ocultaCredencialDeCualquierProveedor(String url) {
        String redactada = MercadoHttpClient.redactar(url);
        assertThat(redactada).doesNotContain("MISECRETO");
        assertThat(redactada).contains("***");
    }

    @Test
    @DisplayName("deja intacta una URL sin credenciales")
    void urlSinCredencial() {
        String url = "https://api.marketstack.com/v1/eod/latest?symbols=SHEL.XLON";
        assertThat(MercadoHttpClient.redactar(url)).isEqualTo(url);
    }

    @Test
    @DisplayName("tolera null y vacío")
    void toleraNuloYVacio() {
        assertThat(MercadoHttpClient.redactar(null)).isNull();
        assertThat(MercadoHttpClient.redactar("")).isEmpty();
    }

    @Test
    @DisplayName("oculta access_key dentro del mensaje de una excepción")
    void ocultaClaveEnMensajeDeExcepcion() {
        String mensaje = "Illegal character in query at index 60: "
                + "https://api.marketstack.com/v1/eod/latest?access_key=SECRETO123&symbols=SHEL XLON";
        assertThat(MercadoHttpClient.redactar(mensaje)).doesNotContain("SECRETO123");
    }

    @Test
    @DisplayName("no toca parámetros que solo terminan en 'key'")
    void noTocaParametrosQueTerminanEnKey() {
        String url = "https://example.com/q?monkey=banana";
        assertThat(MercadoHttpClient.redactar(url)).isEqualTo(url);
    }

    @Test
    @DisplayName("camino de error: el log no expone la clave ni en la URL ni en el mensaje de la excepción")
    void caminoDeErrorNoExponeLaClave() {
        // Se escucha el logger raíz: cubre tanto el log del cliente como los eventos de observabilidad.
        Logger logger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            MercadoHttpClient cliente = new MercadoHttpClient(new ObjectMapper(),
                    () -> Instant.parse("2026-12-01T10:00:00Z"), new MercadosProperties());
            // El espacio en el query hace que URI.create lance IllegalArgumentException cuyo
            // mensaje incluye la URL completa, con la clave.
            String url = "https://api.marketstack.com/v1/eod/latest?access_key=SECRETO123&symbols=SHEL XLON";

            assertThat(cliente.getJsonSinCache(url, Map.of())).isEmpty();

            assertThat(appender.list)
                    .as("el fallo queda registrado")
                    .anySatisfy(evento -> assertThat(evento.getFormattedMessage())
                            .isEqualTo("provider.request.failed"));
            assertThat(appender.list).allSatisfy(evento -> {
                assertThat(evento.getFormattedMessage()).doesNotContain("SECRETO123");
                assertThat(evento.getMDCPropertyMap().values()).noneMatch(v -> v.contains("SECRETO123"));
                if (evento.getThrowableProxy() != null) {
                    assertThat(evento.getThrowableProxy().getMessage()).doesNotContain("SECRETO123");
                }
            });
        } finally {
            logger.detachAppender(appender);
        }
    }
}
