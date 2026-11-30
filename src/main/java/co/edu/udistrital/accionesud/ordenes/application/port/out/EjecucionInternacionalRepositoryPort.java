package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.ordenes.domain.model.TransaccionSimulada;

import java.util.Optional;
import java.util.UUID;

/** Persistencia de fills y transacciones de la ejecución internacional simulada (SCRUM-44). */
public interface EjecucionInternacionalRepositoryPort {

    /**
     * Inserta un fill si su identificador externo no existe.
     *
     * @return {@code true} solo cuando esta llamada insertó la fila; {@code false} si otra llamada
     *         (o otro proceso) ya la había registrado.
     */
    boolean guardarEjecucion(EjecucionSimulada ejecucion);

    /** Consolida la transacción de la orden; solo puede existir una por orden. */
    void guardarTransaccion(TransaccionSimulada transaccion);

    /** Transacción simulada existente para la orden, si la hay. */
    Optional<TransaccionSimulada> buscarTransaccion(UUID ordenId);

    /**
     * Cualquier transacción existente para la orden, simulada o real.
     *
     * <p>Sirve para rechazar la ejecución antes de llamar al broker: una transacción real previa
     * no debe convertirse en simulada por el conflicto de {@code orden_id}.</p>
     */
    boolean existeTransaccion(UUID ordenId);

    /** Número de fills persistidos para la orden; sirve para comprobar idempotencia. */
    int numeroEjecuciones(UUID ordenId);
}
