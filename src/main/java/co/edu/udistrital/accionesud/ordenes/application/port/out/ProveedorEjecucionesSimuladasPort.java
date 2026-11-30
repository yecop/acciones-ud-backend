package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;

import java.util.Optional;

/**
 * Entrega la ejecución producida por el broker simulado internacional (SCRUM-44).
 *
 * <p>Complementa a {@code BrokerOrdenesPort}: el contrato común solo informa estado, cantidad y
 * precio promedio, mientras que aquí se obtienen el identificador del fill y su hora exacta.</p>
 */
public interface ProveedorEjecucionesSimuladasPort {

    /** Ejecución asociada al {@code idCliente} de la orden, si ya fue enviada y ejecutada. */
    Optional<EjecucionSimulada> obtener(String idCliente);
}
