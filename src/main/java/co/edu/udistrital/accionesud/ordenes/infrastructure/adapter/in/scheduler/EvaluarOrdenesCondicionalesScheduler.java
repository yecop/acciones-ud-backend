package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EvaluarOrdenesCondicionalesUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Ejecuta periódicamente la evaluación de órdenes STOP_LOSS y TAKE_PROFIT. */
public class EvaluarOrdenesCondicionalesScheduler {
    private static final Logger log = LoggerFactory.getLogger(EvaluarOrdenesCondicionalesScheduler.class);
    private final EvaluarOrdenesCondicionalesUseCase evaluador;

    public EvaluarOrdenesCondicionalesScheduler(EvaluarOrdenesCondicionalesUseCase evaluador) {
        this.evaluador = evaluador;
    }

    @Scheduled(fixedDelayString = "${accionesud.ordenes.condicionales.intervalo-ms:5000}",
            initialDelayString = "${accionesud.ordenes.condicionales.intervalo-ms:5000}")
    public void evaluar() {
        try {
            evaluador.evaluar();
        } catch (RuntimeException e) {
            log.warn("La evaluación de órdenes condicionales no terminó: {}", e.getMessage());
        }
    }
}
