package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.regex.Pattern;

/**
 * [C10-MAYOR] Redacción de errores del proveedor: se conserva solo una lista blanca de campos y
 * se tachan las parejas clave:valor completas, no solo la palabra clave. Nunca se registran
 * headers, cuerpos crudos ni credenciales.
 */
public final class RedactorSecretos {

    private static final String REDACTADO = "[REDACTADO]";
    private static final int MAX_CUERPO = 8192;
    private static final int MAX_DETALLE = 300;

    // [C10-MAYOR] El guion, la barra baja y también el ESPACIO son separadores válidos:
    // "api key abc123xyz invalid" debe tachar el valor completo, no solo la palabra "api key".
    private static final Pattern PAREJA = Pattern.compile(
            "(?i)\\b(api[ _-]?key[ _-]?id|api[ _-]?key|api[ _-]?secret|secret|token|bearer|basic"
                    + "|authorization|password)\\b\\s*[:=]?\\s*(?:bearer\\s+|basic\\s+)?[^\\s,;}\\\"]+");
    private static final Pattern MARCADOR = Pattern.compile(
            "<ALPACA_(?:API_KEY|API_SECRET|API_KEY_ID)>", Pattern.CASE_INSENSITIVE);

    private RedactorSecretos() {
    }

    public static String redactar(String texto) {
        if (texto == null || texto.isBlank()) {
            return "(detalle no disponible)";
        }
        String limpio = texto.length() > MAX_CUERPO ? texto.substring(0, MAX_CUERPO) : texto;
        limpio = PAREJA.matcher(limpio).replaceAll(REDACTADO);
        limpio = MARCADOR.matcher(limpio).replaceAll(REDACTADO);
        return limpio;
    }

    /** Detalle auditable de un error: solo status, code, requestId y un mensaje recortado. */
    public record ErrorAlpaca(String status, String code, String requestId, String message) {

        public static ErrorAlpaca de(ObjectMapper json, int status, String cuerpo, String requestId) {
            String mensaje = null;
            String code = null;
            try {
                JsonNode nodo = json.readTree(cuerpo == null ? "" : cuerpo);
                if (nodo != null) {
                    code = texto(nodo.get("code"));
                    if (code == null && nodo.has("error")) {
                        code = texto(nodo.get("error").get("code"));
                    }
                    mensaje = texto(nodo.get("message"));
                }
            } catch (Exception e) {
                mensaje = null;
            }
            return new ErrorAlpaca(String.valueOf(status), code, requestId,
                    mensaje == null ? "(detalle no disponible)" : redactar(mensaje));
        }

        private static String texto(JsonNode nodo) {
            return nodo != null && nodo.isTextual() ? nodo.asText() : null;
        }

        public String detalle() {
            StringBuilder detalle = new StringBuilder();
            detalle.append("status=").append(status);
            if (code != null) {
                detalle.append(", code=").append(redactar(code));
            }
            if (requestId != null) {
                detalle.append(", requestId=").append(redactar(requestId));
            }
            detalle.append(", message=").append(redactar(message));
            String resultado = detalle.toString();
            return resultado.length() > MAX_DETALLE ? resultado.substring(0, MAX_DETALLE) : resultado;
        }

        @Override
        public String toString() {
            return detalle();
        }
    }
}
