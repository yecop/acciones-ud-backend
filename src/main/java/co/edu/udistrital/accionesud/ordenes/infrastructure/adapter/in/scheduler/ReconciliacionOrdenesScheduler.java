package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.ordenes.application.port.in.ReconciliarOrdenesUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ProcessTrace;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.SafeExceptionDiagnostics;

/**
 * Cierra la ventana entre «persistir» y «guardar»: solo consulta por {@code client_order_id}, nunca
 * reenvía un POST a ciegas. Se activa únicamente con el adaptador Alpaca.
 */
public class ReconciliacionOrdenesScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReconciliacionOrdenesScheduler.class);

    private final ReconciliarOrdenesUseCase casoDeUso;

    public ReconciliacionOrdenesScheduler(ReconciliarOrdenesUseCase casoDeUso) {
        this.casoDeUso = casoDeUso;
    }

    @Scheduled(fixedDelayString = "${accionesud.integraciones.alpaca-ordenes.reconciliacion.intervalo-ms:30000}",
            initialDelayString = "${accionesud.integraciones.alpaca-ordenes.reconciliacion.intervalo-ms:30000}")
    public void reconciliar() {
        try (ProcessTrace ignored = ProcessTrace.begin()) {
            try {
                casoDeUso.reconciliar();
                ObservabilityEvents.processCompleted("reconciliar_ordenes_alpaca");
            } catch (RuntimeException e) {
                // Un fallo del proveedor no debe detener el scheduler: se reintenta en el próximo ciclo.
                ObservabilityEvents.processFailure("reconciliar_ordenes_alpaca", ObservabilityEvents.outcome(e));
                log.warn("Reconciliación de órdenes Alpaca no completada; {}", SafeExceptionDiagnostics.forLog(e));
            }
        }
    }
}
