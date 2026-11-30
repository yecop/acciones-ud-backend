package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.EjecucionInternacionalRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.ordenes.domain.model.TransaccionSimulada;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Implementación en memoria del repositorio de ejecuciones internacionales (perfil `test`). */
public class EjecucionInternacionalEnMemoriaAdapter implements EjecucionInternacionalRepositoryPort {

    private final Map<String, EjecucionSimulada> ejecuciones = new ConcurrentHashMap<>();
    private final Map<UUID, TransaccionSimulada> transacciones = new ConcurrentHashMap<>();

    @Override
    public boolean guardarEjecucion(EjecucionSimulada ejecucion) {
        return ejecuciones.putIfAbsent(ejecucion.idEjecucionExterna(), ejecucion) == null;
    }

    @Override
    public void guardarTransaccion(TransaccionSimulada transaccion) {
        // Espejo del ON CONFLICT (orden_id) del adaptador JDBC: se actualizan los datos de la
        // ejecución pero se conserva el traceId de la transacción que se insertó primero.
        transacciones.compute(transaccion.ordenId(), (ordenId, actual) -> actual == null
                ? transaccion
                : new TransaccionSimulada(transaccion.id(), ordenId, transaccion.cantidad(),
                        transaccion.precio(), transaccion.ejecutadaEn(), transaccion.referenciaExterna(),
                        actual.traceId(), true));
    }

    @Override
    public Optional<TransaccionSimulada> buscarTransaccion(UUID ordenId) {
        return Optional.ofNullable(transacciones.get(ordenId)).filter(TransaccionSimulada::simulada);
    }

    @Override
    public boolean existeTransaccion(UUID ordenId) {
        return transacciones.containsKey(ordenId);
    }

    @Override
    public int numeroEjecuciones(UUID ordenId) {
        return (int) ejecuciones.values().stream()
                .filter(ejecucion -> ejecucion.ordenId().equals(ordenId))
                .count();
    }
}
