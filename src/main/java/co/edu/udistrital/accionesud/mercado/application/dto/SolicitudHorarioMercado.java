package co.edu.udistrital.accionesud.mercado.application.dto;

/** Horario IANA y ventana diaria que un administrador desea configurar. */
public record SolicitudHorarioMercado(
        String codigo,
        String zonaHoraria,
        String horaApertura,
        String horaCierre) {
}
