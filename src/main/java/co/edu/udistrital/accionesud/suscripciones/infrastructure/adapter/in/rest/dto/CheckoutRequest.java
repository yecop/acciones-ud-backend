package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CheckoutRequest(@NotBlank @Size(max = 30) String planId) {
}
