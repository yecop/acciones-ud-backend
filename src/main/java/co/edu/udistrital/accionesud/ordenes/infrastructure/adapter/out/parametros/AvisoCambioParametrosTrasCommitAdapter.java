package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros;

import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.AvisoCambioParametrosPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

/** Invalida la caché de parámetros solo cuando el cambio administrativo ya quedó confirmado. */
public final class AvisoCambioParametrosTrasCommitAdapter implements AvisoCambioParametrosPort {

    private static final Logger log = LoggerFactory.getLogger(AvisoCambioParametrosTrasCommitAdapter.class);

    private final ParametrosPort parametros;

    public AvisoCambioParametrosTrasCommitAdapter(ParametrosPort parametros) {
        this.parametros = Objects.requireNonNull(parametros);
    }

    @Override
    public void parametroActualizado(String clave) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidar(clave);
                }
            });
        } else {
            invalidar(clave);
        }
    }

    private void invalidar(String clave) {
        try {
            parametros.invalidar();
        } catch (RuntimeException ex) {
            // El commit ya ocurrió; no se debe reportar como rollback una invalidación fallida.
            log.error("No se pudo invalidar la caché tras actualizar el parámetro {}", clave, ex);
        }
    }
}
