package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.http;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
}
