package co.edu.udistrital.accionesud.suscripciones.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Plan de {@code plan_suscripcion}; el {@code codigo} (MENSUAL, ANUAL) es su id público. */
public record Plan(short id, String codigo, String nombre, Periodo periodo, BigDecimal precio, String moneda) {

    public enum Periodo {
        MENSUAL("month"),
        ANUAL("year");

        private final String intervaloStripe;

        Periodo(String intervaloStripe) {
            this.intervaloStripe = intervaloStripe;
        }

        public String intervaloStripe() {
            return intervaloStripe;
        }
    }

    public Plan {
        Objects.requireNonNull(codigo);
        Objects.requireNonNull(nombre);
        Objects.requireNonNull(periodo);
        Objects.requireNonNull(precio);
        Objects.requireNonNull(moneda);
    }
}
