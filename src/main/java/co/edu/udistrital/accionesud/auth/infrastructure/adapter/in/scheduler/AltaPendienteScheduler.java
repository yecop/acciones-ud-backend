package co.edu.udistrital.accionesud.auth.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.auth.application.port.in.ReintentarAltasPendientesUseCase;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ProcessTrace;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.SafeExceptionDiagnostics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

public class AltaPendienteScheduler {

    private static final Logger log = LoggerFactory.getLogger(AltaPendienteScheduler.class);

    private final ReintentarAltasPendientesUseCase reintentar;
    private final int maximoPorCiclo;

    public AltaPendienteScheduler(ReintentarAltasPendientesUseCase reintentar, int maximoPorCiclo) {
        this.reintentar = reintentar;
        this.maximoPorCiclo = maximoPorCiclo;
    }

    @Scheduled(fixedDelayString = "${accionesud.auth.reintento.intervalo-segundos:60}",
            initialDelayString = "${accionesud.auth.reintento.intervalo-segundos:60}",
            timeUnit = TimeUnit.SECONDS)
    public void ejecutar() {
        try (ProcessTrace ignored = ProcessTrace.begin()) {
            try {
                int completadas = reintentar.reintentar(maximoPorCiclo);
                ObservabilityEvents.processCompleted("reintentar_altas_pendientes");
            } catch (RuntimeException e) {
                ObservabilityEvents.processFailure("reintentar_altas_pendientes", ObservabilityEvents.outcome(e));
                log.error("Falló el reintento de altas pendientes; {}", SafeExceptionDiagnostics.forLog(e));
            }
        }
    }
}
