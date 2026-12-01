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
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;

/**
 * Proveedor internacional basado en Marketstack.
 *
 * <p>A diferencia de Alpha Vantage, Finnhub y Polygon, el plan gratuito de
 * Marketstack SÍ entrega datos de la Bolsa de Londres (LSE / MIC {@code XLON}).
 * Usa {@code GET /v1/eod/latest?symbols=<SIMBOLO>&access_key=<key>} que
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

    /**
     * El plan gratuito de Marketstack solo cubre la Bolsa de Londres (LSE / MIC XLON). Tokio (TSE)
     * y Sídney (ASX) no están incluidos, así que el proveedor no los soporta y el orquestador pasa
     * directo al respaldo sin consumir la cuota mensual de Marketstack en consultas que fallarían.
     */
    @Override
    public boolean soporta(CodigoMercado codigo) {
        return codigo == CodigoMercado.LSE;
    }

    /**
     * El cierre EOD solo cambia una vez por día: no se vuelve a pedir el mismo ticker antes de
     * este intervalo (configurable), para no gastar la cuota mensual en datos repetidos.
     */
    @Override
    public Duration intervaloMinimoReconsulta() {
        return Duration.ofHours(config.getIntervaloReconsultaHoras());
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
                    // El dato es un cierre EOD: se marca con su fecha REAL ('date'), no con la hora de
                    // consulta, para que la política de antigüedad no lo presente como vigente (y no se
                    // use un cierre antiguo en la simulación de órdenes). Si falta, se descarta el dato.
                    Instant actualizadoEn = fechaDelDato(dato.path("date"));
                    if (actualizadoEn == null) {
                        return Optional.empty();
                    }
                    return Optional.of(Cotizacion.de(ticker, precio, null, null, volumen, actualizadoEn, nombre()));
                });
    }

    /**
     * Formato de fecha de Marketstack: ISO con offset "básico" sin dos puntos, p. ej.
     * "2026-03-27T00:00:00+0000". El {@code DateTimeFormatter.ISO_OFFSET_DATE_TIME} estándar exige
     * "+00:00", por eso se construye uno que acepte el offset en formato "+HHmm".
     */
    private static final DateTimeFormatter FORMATO_MARKETSTACK = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd'T'HH:mm:ss")
            .appendOffset("+HHMM", "Z")
            .toFormatter();

    /**
     * Interpreta el campo {@code date} de Marketstack como el instante real del cierre. Acepta
     * tanto el formato de Marketstack ("+0000") como el ISO estándar ("+00:00"/"Z"). Devuelve
     * {@code null} si está ausente o no es parseable, para que la cotización se descarte en lugar
     * de marcarse con una fecha incorrecta.
     */
    private static Instant fechaDelDato(JsonNode nodo) {
        if (nodo == null || nodo.isMissingNode() || nodo.isNull()) {
            return null;
        }
        String texto = nodo.asText().trim();
        try {
            return OffsetDateTime.parse(texto, FORMATO_MARKETSTACK).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(texto).toInstant();
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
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
