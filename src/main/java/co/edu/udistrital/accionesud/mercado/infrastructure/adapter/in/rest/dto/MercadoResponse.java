package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto;

import java.util.List;

/**
 * Representación REST de un mercado y su horario de operación.
 */
public record MercadoResponse(
        String codigo,
        String nombre,
        String zonaHoraria,
        String horaApertura,
        String horaCierre,
        String diasHabiles,
        List<Feriado> feriados) {

    /** Feriado registrado; el administrador los consulta para poder quitarlos. */
    public record Feriado(String fecha, String descripcion) { }
}
