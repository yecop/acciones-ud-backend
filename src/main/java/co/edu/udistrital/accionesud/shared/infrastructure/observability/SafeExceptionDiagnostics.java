package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import java.util.ArrayList;
import java.util.List;

/** Safe, bounded diagnostics for exceptions. Never includes exception messages or raw causes. */
public final class SafeExceptionDiagnostics {
    private static final int MAX_CAUSE_DEPTH = 8;
    private static final int MAX_STACK_FRAMES = 5;

    private SafeExceptionDiagnostics() { }

    public static boolean isProviderFailure(Throwable error) {
        return providerCause(error) != null;
    }

    /** Provider failures expose only the exception type; internal failures also get bounded frames. */
    public static String forLog(Throwable error) {
        if (error == null) return "errorType=unknown";
        Throwable provider = providerCause(error);
        if (provider != null) return "errorType=" + type(provider);

        return "errorType=" + type(error) + "; stackFrames=" + stackFrames(error);
    }

    /** Safe type-only diagnostic for malformed or rejected third-party payloads. */
    public static String typeOnly(Throwable error) {
        return "errorType=" + type(error);
    }

    private static String stackFrames(Throwable error) {
        StackTraceElement[] frames = error.getStackTrace();
        List<String> safe = new ArrayList<>(Math.min(frames.length, MAX_STACK_FRAMES));
        for (int i = 0; i < frames.length && i < MAX_STACK_FRAMES; i++) {
            StackTraceElement frame = frames[i];
            safe.add(identifier(frame.getClassName()) + "." + identifier(frame.getMethodName())
                    + "#" + frame.getLineNumber());
        }
        return "[" + String.join(",", safe) + "]";
    }

    private static Throwable providerCause(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = current.getCause()) {
            String type = current.getClass().getName();
            if (type.contains("PasarelaNoDisponible") || type.contains("ProveedorNoDisponible")
                    || type.contains("BrokerNoDisponible") || type.contains("HttpTimeoutException")
                    || type.startsWith("java.net.") || type.startsWith("javax.mail.")
                    || type.startsWith("org.springframework.web.client.RestClientException")
                    || type.startsWith("com.stripe.exception.")) {
                return current;
            }
        }
        return null;
    }

    private static String type(Throwable error) {
        return identifier(error.getClass().getName());
    }

    private static String identifier(String value) {
        return value == null ? "unknown" : value.replaceAll("[^A-Za-z0-9_.$-]", "_");
    }
}
