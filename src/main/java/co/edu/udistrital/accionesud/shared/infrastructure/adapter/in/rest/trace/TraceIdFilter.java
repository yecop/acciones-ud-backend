package co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.trace;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TraceIdFilter.class);

    public static final String HEADER = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";
    public static final String ATRIBUTO = TraceIdFilter.class.getName() + ".traceId";

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = resolverTraceId(request.getHeader(HEADER));
        request.setAttribute(ATRIBUTO, traceId);
        response.setHeader(HEADER, traceId);
        String previo = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            log.info("http.request.completed method={} status={}", metodoSeguro(request.getMethod()), response.getStatus());
            restaurar(MDC_KEY, previo);
        }
    }

    private String metodoSeguro(String method) {
        return java.util.Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS").contains(method)
                ? method : "UNKNOWN";
    }

    private void restaurar(String clave, String valor) {
        if (valor == null) MDC.remove(clave); else MDC.put(clave, valor);
    }

    private String resolverTraceId(String valorRecibido) {
        if (valorRecibido == null) {
            return UUID.randomUUID().toString();
        }
        String valor = valorRecibido.trim();
        if (UUID_PATTERN.matcher(valor).matches()) {
            return valor;
        }
        return UUID.randomUUID().toString();
    }
}
