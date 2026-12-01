package co.edu.udistrital.accionesud.seguimiento.domain.model;

import java.math.BigDecimal;

/**
 * Condiciones soportadas de {@code alerta_precio.condicion}. {@code VARIACION_DIARIA} existe en el
 * esquema pero no se ofrece: las cotizaciones en caché no traen el cierre anterior para calcularla.
 */
public enum CondicionAlerta {
    /** El precio llega o supera el umbral. */
    POR_ENCIMA,
    /** El precio llega o baja del umbral. */
    POR_DEBAJO;

    public boolean seCumple(BigDecimal precio, BigDecimal umbral) {
        int comparacion = precio.compareTo(umbral);
        return this == POR_ENCIMA ? comparacion >= 0 : comparacion <= 0;
    }
}
