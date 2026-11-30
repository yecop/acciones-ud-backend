package co.edu.udistrital.accionesud.ordenes.application.port.in;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;

/** Caso de uso T1→T2 para una orden de EE. UU. (SCRUM-43). */
public interface EnviarOrdenAlpacaUseCase {

    OrdenBroker.Respuesta enviar(OrdenLocal orden);
}
