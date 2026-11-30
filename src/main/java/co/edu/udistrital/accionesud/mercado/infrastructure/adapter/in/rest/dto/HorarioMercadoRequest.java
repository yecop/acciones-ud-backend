package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto;

/** Zona IANA y ventana diaria enviadas por un administrador. */
public record HorarioMercadoRequest(
        String zonaHoraria,
        String horaApertura,
        String horaCierre) {
}
