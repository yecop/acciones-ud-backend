package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.util.UUID;

/** Emits categorical, secret-free observability events. Never accepts a Throwable or provider text. */
public final class ObservabilityEvents {
    private static final Logger LOG = LoggerFactory.getLogger("observability.events");

    private ObservabilityEvents() { }

    public static void providerFailure(String provider, String operation, String outcome) {
        emit("provider.request.failed", provider, operation, outcome);
    }

    public static void quotaExhausted(String provider, String operation) {
        emit("provider.quota.exhausted", provider, operation, "rejected");
    }

    public static void processFailure(String operation, String outcome) {
        emit("process.execution.failed", "", operation, outcome);
    }

    public static void processCompleted(String operation) {
        emit("process.execution.completed", "", operation, "success");
    }

    public static String outcome(Throwable error) {
        if (error instanceof java.net.http.HttpTimeoutException || error instanceof java.util.concurrent.TimeoutException) return "timeout";
        if (error instanceof InterruptedException) return "interrupted";
        if (error instanceof java.io.IOException) return "io_error";
        return "unexpected_error";
    }

    private static void emit(String event, String provider, String operation, String outcome) {
        String previousEvent = MDC.get("event");
        String previousProvider = MDC.get("provider");
        String previousOperation = MDC.get("operation");
        String previousOutcome = MDC.get("outcome");
        String previousTraceId = MDC.get("traceId");
        try {
            MDC.put("event", event);
            if (provider == null || provider.isBlank()) MDC.remove("provider"); else MDC.put("provider", provider);
            MDC.put("operation", operation);
            MDC.put("outcome", outcome);
            if (previousTraceId == null) MDC.put("traceId", UUID.randomUUID().toString());
            if (event.endsWith("failed") || event.endsWith("exhausted")) LOG.warn(event);
            else LOG.info(event);
        } finally {
            restore("event", previousEvent);
            restore("provider", previousProvider);
            restore("operation", previousOperation);
            restore("outcome", previousOutcome);
            restore("traceId", previousTraceId);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }
}
