package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto;

/** Feriado enviado por un administrador. */
public record FeriadoMercadoRequest(
        String fecha,
        String descripcion) {
}
