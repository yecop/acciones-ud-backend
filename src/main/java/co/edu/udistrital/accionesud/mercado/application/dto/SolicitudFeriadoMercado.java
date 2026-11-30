package co.edu.udistrital.accionesud.mercado.application.dto;

/** Feriado que un administrador desea dar de alta. */
public record SolicitudFeriadoMercado(
        String codigo,
        String fecha,
        String descripcion) {
}
