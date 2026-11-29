package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.suscripciones.application.dto.CheckoutSuscripcion;

import java.time.Instant;

/** La suscripción queda PENDIENTE; el front redirige a {@code urlPago}. */
public record CheckoutResponse(SuscripcionResponse suscripcion, String urlPago, Instant expiraEn) {

    public static CheckoutResponse desde(CheckoutSuscripcion c) {
        return new CheckoutResponse(SuscripcionResponse.desde(c.suscripcion()), c.urlPago(), c.expiraEn());
    }
}
