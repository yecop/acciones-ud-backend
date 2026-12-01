package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.internacional;

import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.Cotizacion;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ProveedorDatosMercadoPort.EstadoReportado;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.http.MercadoHttpClient;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Proveedor internacional basado en Marketstack.
 *
 * <p>A diferencia de Alpha Vantage, Finnhub y Polygon, el plan gratuito de
 * Marketstack SÍ entrega datos de la Bolsa de Londres (LSE / MIC {@code XLON}).
 * Usa {@code GET /v1/eod/latest?symbols=<SIMBOLO>&access_token=<key>} que
 * devuelve el último cierre disponible (EOD, no tiempo real).</p>
 *
 * <p>El símbolo se construye como {@code TICKER.<MIC>} (p. ej. {@code SHEL.XLON}),
 * según los sufijos configurados para la clave {@code MARKETSTACK} en
 * {@link MercadosProperties.Internacional}.</p>
 *
 * <p>Marketstack no expone un endpoint de estado de mercado, por lo que
 * {@link #consultar(CodigoMercado)} devuelve vacío y el estado se resuelve por
 * horario en el dominio; su aporte real es la cotización EOD.</p>
 */
@Component
public class MarketstackProveedor implements ProveedorInternacional {

    private final MercadosProperties.Marketstack config;
    private final MercadoHttpClient httpClient;

    public MarketstackProveedor(MercadosProperties properties, MercadoHttpClient httpClient) {
        this.config = properties.getProveedores().getMarketstack();
        this.httpClient = httpClient;
    }

    @Override
    public String nombre() {
        return "MARKETSTACK";
    }

    @Override
    public boolean estaDisponible() {
        return config.estaConfigurado();
    }

    /** Marketstack no reporta estado de mercado; el estado se calcula por horario. */
    @Override
    public Optional<EstadoReportado> consultar(CodigoMercado codigo) {
        return Optional.empty();
    }

    /**
     * {@code GET /v1/eod/latest?symbols=SHEL.XLON&access_key=<key>}. La respuesta trae
     * un arreglo {@code data}; se toma el primer elemento y su campo {@code close}.
     * Marketstack no entrega bid/ask, por lo que la cotización se crea solo con el precio.
     */
    @Override
    public Optional<Cotizacion> cotizar(String simbolo, String ticker, Instant recibidoEn) {
        if (!estaDisponible()) {
            return Optional.empty();
        }
        String url = config.getBaseUrl() + "/eod/latest?access_key=" + config.getApiKey()
                + "&symbols=" + URLEncoder.encode(simbolo, StandardCharsets.UTF_8);
        return httpClient.getJsonSinCache(url, Map.of())
                .map(json -> json.path("data").path(0))
                .flatMap(dato -> {
                    BigDecimal precio = decimal(dato.path("close"));
                    if (precio == null) {
                        return Optional.empty();
                    }
                    long volumen = dato.path("volume").asLong(0);
                    return Optional.of(Cotizacion.de(ticker, precio, null, null, volumen, recibidoEn, nombre()));
                });
    }

    private static BigDecimal decimal(JsonNode nodo) {
        if (nodo == null || nodo.isMissingNode() || nodo.isNull()) {
            return null;
        }
        try {
            BigDecimal valor = new BigDecimal(nodo.asText().trim());
            return valor.signum() > 0 ? valor : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
