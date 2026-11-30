package co.edu.udistrital.accionesud.ordenes.application.port.out;

/**
 * [C9-MAYOR] El reconciliador no tiene request HTTP: este puerto coloca el traceId determinista
 * en la traza (MDC) antes de T2.
 */
public interface TrazabilidadWorkerPort {

    void establecer(String traceId);
}
