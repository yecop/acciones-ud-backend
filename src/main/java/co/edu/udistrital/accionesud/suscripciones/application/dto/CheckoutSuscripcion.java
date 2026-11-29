package co.edu.udistrital.accionesud.suscripciones.application.dto;

import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;

import java.time.Instant;

/** Suscripción pendiente y página de Stripe Checkout a la que se redirige al usuario. */
public record CheckoutSuscripcion(Suscripcion suscripcion, String urlPago, Instant expiraEn) {
}
