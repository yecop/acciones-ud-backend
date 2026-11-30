package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto;

/** Ventana UTC de la restricción enviada por un administrador. */
public record RestriccionMercadoRequest(
        String motivo,
        String iniciaEn,
        String terminaEn) {
}
