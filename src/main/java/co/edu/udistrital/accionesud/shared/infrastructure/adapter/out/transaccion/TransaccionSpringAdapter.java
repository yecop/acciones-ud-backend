package co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion;

import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.evento.EntregasPendientes;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * {@link TransaccionPort} sobre el gestor de transacciones de Spring (JDBC/PostgreSQL).
 * Propagación REQUIRED: una llamada anidada se une a la transacción exterior. Una excepción no
 * verificada hace rollback.
 *
 * <p>La transacción exterior entrega los eventos publicados después de terminar, cuando ya
 * devolvió su conexión al pool (ver {@link EntregasPendientes}). Si hubo rollback no hay nada que
 * entregar.</p>
 */
public class TransaccionSpringAdapter implements TransaccionPort {

    private final TransactionTemplate plantilla;

    public TransaccionSpringAdapter(TransactionTemplate plantilla) {
        this.plantilla = Objects.requireNonNull(plantilla);
    }

    @Override
    public <T> T enTransaccion(Supplier<T> trabajo) {
        boolean exterior = !TransactionSynchronizationManager.isActualTransactionActive()
                && !EntregasPendientes.abiertas();
        if (!exterior) {
            return plantilla.execute(estado -> trabajo.get());
        }
        EntregasPendientes.abrir();
        T resultado;
        List<Runnable> entregas;
        try {
            resultado = plantilla.execute(estado -> trabajo.get());
        } finally {
            entregas = EntregasPendientes.cerrar();
        }
        entregas.forEach(Runnable::run);
        return resultado;
    }
}
