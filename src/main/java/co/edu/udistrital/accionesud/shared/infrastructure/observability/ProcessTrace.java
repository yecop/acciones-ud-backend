package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import org.slf4j.MDC;

import java.util.UUID;

/** Installs an isolated trace for a background job and restores the prior MDC on close. */
public final class ProcessTrace implements AutoCloseable {
    private final String previousTrace;

    private ProcessTrace(String traceId) {
        previousTrace = MDC.get("traceId");
        MDC.put("traceId", traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId);
    }

    public static ProcessTrace begin() { return new ProcessTrace(null); }
    public static ProcessTrace begin(String traceId) { return new ProcessTrace(traceId); }

    @Override public void close() {
        restore("traceId", previousTrace);
    }

    private static void restore(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }
}
