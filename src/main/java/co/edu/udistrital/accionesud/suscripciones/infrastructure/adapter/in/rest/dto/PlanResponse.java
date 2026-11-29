package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.suscripciones.domain.model.Plan;

import java.math.RoundingMode;

/** {@code id} es el código del plan (MENSUAL, ANUAL); el precio va como texto con dos decimales. */
public record PlanResponse(String id, String nombre, String precio, String moneda, String periodo) {

    public static PlanResponse desde(Plan p) {
        return new PlanResponse(p.codigo(), p.nombre(), p.precio().setScale(2, RoundingMode.HALF_UP).toPlainString(),
                p.moneda(), p.periodo().name());
    }
}
