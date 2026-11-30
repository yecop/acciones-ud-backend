package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;

import java.util.Optional;

/**
 * El enum {@code OrdenBroker.Estado} no modela {@code pending_cancel}, {@code stopped} ni
 * {@code unknown}. El adaptador guarda el estado exacto observado y el caso de uso lo lee por este
 * puerto, sin cambiar la firma de {@code BrokerOrdenesPort}.
 */
public interface UltimoEstadoPort {

    Optional<EstadoExterno> ultimoEstado(String clientOrderId);
}
