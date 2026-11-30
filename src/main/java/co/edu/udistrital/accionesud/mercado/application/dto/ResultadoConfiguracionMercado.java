package co.edu.udistrital.accionesud.mercado.application.dto;

/**
 * Confirmación de un cambio administrativo. En el alta de restricciones {@code entidadId}
 * contiene el UUID generado, utilizable para la baja.
 */
public record ResultadoConfiguracionMercado(
        String codigo,
        String operacion,
        String entidadId) {
}
