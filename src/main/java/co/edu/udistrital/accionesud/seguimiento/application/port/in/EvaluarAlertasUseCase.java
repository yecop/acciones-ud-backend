package co.edu.udistrital.accionesud.seguimiento.application.port.in;

/** Revisa las alertas activas contra las cotizaciones en caché (SCRUM-55). */
public interface EvaluarAlertasUseCase {

    /** @return cuántas alertas se dispararon en esta pasada. */
    int evaluar();
}
