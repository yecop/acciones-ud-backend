package co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.propuestas.application.port.in.VencerPropuestasUseCase;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.trace.TraceIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.UUID;

/** Marca VENCIDA, con historial y auditoría, cada propuesta vigente cuya fecha ya pasó. */
public class VencimientoPropuestasScheduler {

    private static final Logger log = LoggerFactory.getLogger(VencimientoPropuestasScheduler.class);

    private final VencerPropuestasUseCase vencer;
    private final int maximoPorCiclo;

    public VencimientoPropuestasScheduler(VencerPropuestasUseCase vencer, int maximoPorCiclo) {
        this.vencer = vencer;
        this.maximoPorCiclo = maximoPorCiclo;
    }

    @Scheduled(fixedDelayString = "${accionesud.propuestas.vencimiento.intervalo-ms:60000}",
            initialDelayString = "${accionesud.propuestas.vencimiento.intervalo-ms:60000}")
    public void ejecutar() {
        MDC.put(TraceIdFilter.MDC_KEY, UUID.randomUUID().toString());
        try {
            int vencidas = vencer.vencer(maximoPorCiclo);
            if (vencidas > 0) {
                log.info("Propuestas vencidas: {}", vencidas);
            }
        } catch (RuntimeException e) {
            log.error("Falló el vencimiento de propuestas", e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
