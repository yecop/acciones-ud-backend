package co.edu.udistrital.accionesud.mercado.application.dto;

/** Ventana UTC de una restricción que un administrador desea dar de alta. */
public record SolicitudRestriccionMercado(
        String codigo,
        String motivo,
        String iniciaEn,
        String terminaEn) {
}
