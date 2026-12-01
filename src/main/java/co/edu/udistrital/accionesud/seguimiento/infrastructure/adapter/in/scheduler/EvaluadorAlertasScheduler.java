package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.seguimiento.application.port.in.EvaluarAlertasUseCase;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ProcessTrace;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.SafeExceptionDiagnostics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


/**
 * Evalúa las alertas activas cada {@code accionesud.alertas.intervalo-ms} con las cotizaciones en
 * caché (SCRUM-55). No llama a los proveedores: eso lo hace solo el actualizador de cotizaciones.
 */
@Component
@Profile("!test")
@ConditionalOnProperty(prefix = "accionesud.alertas", name = "evaluador-habilitado", havingValue = "true",
        matchIfMissing = true)
public class EvaluadorAlertasScheduler {

    private static final Logger log = LoggerFactory.getLogger(EvaluadorAlertasScheduler.class);

    private final EvaluarAlertasUseCase evaluar;

    public EvaluadorAlertasScheduler(EvaluarAlertasUseCase evaluar) {
        this.evaluar = evaluar;
    }

    @Scheduled(fixedDelayString = "${accionesud.alertas.intervalo-ms:15000}",
            initialDelayString = "${accionesud.alertas.retardo-inicial-ms:10000}")
    public void evaluar() {
        try (ProcessTrace ignored = ProcessTrace.begin()) {
            try {
                int disparadas = evaluar.evaluar();
                ObservabilityEvents.processCompleted("evaluar_alertas");
            } catch (RuntimeException e) {
                ObservabilityEvents.processFailure("evaluar_alertas", ObservabilityEvents.outcome(e));
                log.warn("Falló la evaluación de alertas de precio; {}", SafeExceptionDiagnostics.forLog(e));
            }
        }
    }
}
