package co.edu.udistrital.accionesud.suscripciones.application.port.in;

import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.ResultadoEvento;

/** Aplica los avisos de Stripe; un aviso repetido no duplica pagos ni cambios de estado. */
public interface ProcesarEventoSuscripcionUseCase {

    ResultadoEvento procesar(EventoSuscripcion evento);
}
