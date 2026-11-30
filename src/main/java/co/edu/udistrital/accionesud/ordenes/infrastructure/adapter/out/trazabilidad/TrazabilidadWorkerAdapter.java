package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.trazabilidad;

import co.edu.udistrital.accionesud.ordenes.application.port.out.TrazabilidadWorkerPort;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.trace.TraceIdFilter;
import org.slf4j.MDC;

/** [C9-MAYOR] Coloca el traceId determinista del reconciliador en el MDC antes de T2. */
public class TrazabilidadWorkerAdapter implements TrazabilidadWorkerPort {

    @Override
    public void establecer(String traceId) {
        MDC.put(TraceIdFilter.MDC_KEY, traceId);
    }
}
