package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler;

import co.edu.udistrital.accionesud.ordenes.application.port.in.ProcesarOrdenesProgramadasUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Activa periódicamente la reevaluación y el despacho de órdenes en cola. */
public class OrdenesProgramadasScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(OrdenesProgramadasScheduler.class);
    private final ProcesarOrdenesProgramadasUseCase casoDeUso;

    public OrdenesProgramadasScheduler(ProcesarOrdenesProgramadasUseCase casoDeUso) {
        this.casoDeUso = casoDeUso;
    }

    @Scheduled(fixedDelayString = "${accionesud.ordenes.programadas.intervalo-ms:30000}",
            initialDelayString = "${accionesud.ordenes.programadas.intervalo-ms:30000}")
    public void procesar() {
        try {
            casoDeUso.procesar();
        } catch (RuntimeException e) {
            LOG.warn("No se completó el ciclo de órdenes programadas: {}", e.getMessage());
        }
    }
}
