package co.edu.udistrital.accionesud.auditoria.application.dto;

import java.time.Instant;

/**
 * Consulta de eventos de auditoría (SCRUM-42). Todos los filtros son opcionales y la página
 * empieza en 0.
 *
 * @param tipo           acción exacta; {@code null} para no filtrar.
 * @param referenciaId   id exacto de la entidad afectada; {@code null} para no filtrar.
 * @param desde          instante mínimo, inclusive; {@code null} para no filtrar.
 * @param hastaExclusivo instante máximo, exclusivo; {@code null} para no filtrar. El controlador
 *                       lo calcula como el inicio del día siguiente a {@code hasta}.
 * @param pagina         página solicitada, desde 0.
 * @param tamano         tamaño de la página, entre 1 y {@value #TAMANO_MAXIMO}.
 */
public record FiltroEventosAuditoria(String tipo,
                                     String referenciaId,
                                     Instant desde,
                                     Instant hastaExclusivo,
                                     int pagina,
                                     int tamano) {

    public static final int TAMANO_MAXIMO = 100;

    public FiltroEventosAuditoria {
        if (pagina < 0) {
            throw new IllegalArgumentException("La página no puede ser negativa");
        }
        if (tamano < 1 || tamano > TAMANO_MAXIMO) {
            throw new IllegalArgumentException("El tamaño debe estar entre 1 y " + TAMANO_MAXIMO);
        }
        if (desde != null && hastaExclusivo != null && !desde.isBefore(hastaExclusivo)) {
            throw new IllegalArgumentException("El rango de fechas no es válido");
        }
        tipo = normalizar(tipo);
        referenciaId = normalizar(referenciaId);
    }

    public long desplazamiento() {
        return (long) pagina * tamano;
    }

    private static String normalizar(String valor) {
        return valor == null || valor.isBlank() ? null : valor.strip();
    }
}
