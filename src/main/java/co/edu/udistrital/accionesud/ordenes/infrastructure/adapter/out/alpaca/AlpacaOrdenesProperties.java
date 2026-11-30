package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;

/**
 * Configuración de trading de Alpaca (SCRUM-43), bajo
 * {@code accionesud.integraciones.alpaca-ordenes.*}. Se usa un prefijo hermano de
 * {@code accionesud.integraciones.broker} (que es un escalar: {@code simulado|alpaca}) para que
 * {@code @ConditionalOnProperty} pueda leer el selector sin ambigüedad. Los valores llegan desde
 * variables de entorno; nunca se escriben credenciales reales en el repositorio.
 */
@ConfigurationProperties(prefix = "accionesud.integraciones.alpaca-ordenes")
public class AlpacaOrdenesProperties {

    private String apiKey = "";
    private String apiSecret = "";
    private String baseUrl = "https://paper-api.alpaca.markets";
    private long timeoutMs = 5000;
    /** Por defecto un POST por orden: el duplicado se resuelve solo con GET. */
    private boolean reenvioIncierto = false;
    private long observacionInciertoSegundos = 300;
    private int maximoIntentos = 3;
    private int consultasVerificacion = 3;
    private List<String> codigosDuplicado = List.of("client_order_id_exists", "duplicate_client_order_id");
    /** [C2-CRÍTICO] Solo estos códigos son rechazo terminal; los demás 422 siguen la regla segura. */
    private List<String> codigosRechazoValidacion = List.of("invalid_limit_price", "invalid_qty",
            "invalid_quantity", "invalid_symbol", "invalid_side", "invalid_type",
            "invalid_time_in_force", "invalid_order", "validation_failed");

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getApiSecret() {
        return apiSecret;
    }

    public void setApiSecret(String apiSecret) {
        this.apiSecret = apiSecret;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public boolean isReenvioIncierto() {
        return reenvioIncierto;
    }

    public void setReenvioIncierto(boolean reenvioIncierto) {
        this.reenvioIncierto = reenvioIncierto;
    }

    public long getObservacionInciertoSegundos() {
        return observacionInciertoSegundos;
    }

    public void setObservacionInciertoSegundos(long observacionInciertoSegundos) {
        this.observacionInciertoSegundos = observacionInciertoSegundos;
    }

    public int getMaximoIntentos() {
        return maximoIntentos;
    }

    public void setMaximoIntentos(int maximoIntentos) {
        this.maximoIntentos = maximoIntentos;
    }

    public int getConsultasVerificacion() {
        return consultasVerificacion;
    }

    public void setConsultasVerificacion(int consultasVerificacion) {
        this.consultasVerificacion = consultasVerificacion;
    }

    public List<String> getCodigosDuplicado() {
        return codigosDuplicado;
    }

    public void setCodigosDuplicado(List<String> codigosDuplicado) {
        this.codigosDuplicado = codigosDuplicado;
    }

    public boolean esDuplicado(String code) {
        return code != null && codigosDuplicado.stream().anyMatch(code::equalsIgnoreCase);
    }

    public boolean esRechazoValidacion(String code) {
        return code != null && codigosRechazoValidacion.stream().anyMatch(code::equalsIgnoreCase);
    }

    /** [C10-MAYOR] Falla en el arranque sin imprimir la URL ni sus credenciales. */
    public void validar() {
        try {
            URI uri = URI.create(baseUrl == null ? "" : baseUrl);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("url-invalida");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "La configuración base de Alpaca no es válida (se requiere HTTPS sin credenciales en la URL)");
        }
        // El techo lo elige la operación (3 por defecto); la BD solo exige un contador >= 0.
        if (timeoutMs <= 0 || maximoIntentos < 1 || consultasVerificacion < 1) {
            throw new IllegalStateException("La configuración de reintentos de Alpaca no es válida");
        }
    }

    @Override
    public String toString() {
        return "AlpacaOrdenesProperties[baseUrl configurada, reenvioIncierto=" + reenvioIncierto + "]";
    }
}
