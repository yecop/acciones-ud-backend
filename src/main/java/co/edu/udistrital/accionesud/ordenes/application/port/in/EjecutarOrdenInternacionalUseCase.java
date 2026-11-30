package co.edu.udistrital.accionesud.ordenes.application.port.in;

import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudEjecucionInternacional;

/**
 * Ejecuta una orden internacional de forma simulada a través del broker común (SCRUM-44).
 *
 * <p>La orden debe existir previamente: la creación y reserva de fondos pertenecen a otro story.
 * La ejecución es idempotente por {@code ordenId}.</p>
 */
public interface EjecutarOrdenInternacionalUseCase {

    ResultadoEjecucionInternacional ejecutar(SolicitudEjecucionInternacional solicitud);
}
