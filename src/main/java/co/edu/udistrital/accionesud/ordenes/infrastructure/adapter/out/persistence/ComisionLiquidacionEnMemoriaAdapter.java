package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionLiquidada;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Adaptador en memoria para pruebas y perfiles sin base de datos (SCRUM-45). */
public class ComisionLiquidacionEnMemoriaAdapter implements ComisionLiquidacionRepositoryPort {

    private final Map<UUID, ComisionLiquidada> comisiones = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> transacciones = new ConcurrentHashMap<>();
    private final Set<UUID> simuladas = ConcurrentHashMap.newKeySet();

    @Override
    public Optional<ComisionLiquidada> buscarPorTransaccion(UUID transaccionId) {
        return Optional.ofNullable(comisiones.get(transaccionId));
    }

    @Override
    public boolean existeTransaccionReal(UUID transaccionId, UUID ordenId) {
        return ordenId != null && ordenId.equals(transacciones.get(transaccionId))
                && !simuladas.contains(transaccionId);
    }

    @Override
    public boolean guardar(ComisionLiquidada comision) {
        return comisiones.putIfAbsent(comision.transaccionId(), comision) == null;
    }

    @Override
    public int contarPorTransaccion(UUID transaccionId) {
        return comisiones.containsKey(transaccionId) ? 1 : 0;
    }

    /** Simula la transacción real confirmada por el flujo de ejecución. */
    public void registrarTransaccion(UUID transaccionId, UUID ordenId) {
        transacciones.put(transaccionId, ordenId);
        simuladas.remove(transaccionId);
    }

    /** Simula una transacción de SCRUM-44, que no debe generar comisión. */
    public void registrarTransaccionSimulada(UUID transaccionId, UUID ordenId) {
        transacciones.put(transaccionId, ordenId);
        simuladas.add(transaccionId);
    }
}
