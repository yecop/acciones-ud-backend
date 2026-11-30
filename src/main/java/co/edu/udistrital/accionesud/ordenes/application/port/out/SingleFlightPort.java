package co.edu.udistrital.accionesud.ordenes.application.port.out;

import java.util.function.Supplier;

/**
 * [C3-CRÍTICO] Un solo envío en vuelo por {@code client_order_id}, incluso entre instancias.
 * La implementación real usa {@code pg_advisory_lock}; en pruebas se inyecta un fake.
 */
public interface SingleFlightPort {

    <T> T conLock(String clientOrderId, Supplier<T> trabajo);
}
