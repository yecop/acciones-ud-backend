package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.seguimiento.application.port.in.EvaluarAlertasUseCase;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.trace.TraceIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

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
        // Fuera de una solicitud HTTP no hay traceId; la auditoría lo exige.
        MDC.put(TraceIdFilter.MDC_KEY, UUID.randomUUID().toString());
        try {
            int disparadas = evaluar.evaluar();
            if (disparadas > 0) {
                log.info("Alertas de precio disparadas: {}", disparadas);
            }
        } catch (RuntimeException e) {
            log.warn("Falló la evaluación de alertas de precio: {}", e.getMessage(), e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
