package co.edu.udistrital.accionesud.notificaciones.infrastructure.adapter.in.evento;

import co.edu.udistrital.accionesud.notificaciones.application.port.in.ProcesarEventoUseCase;
import co.edu.udistrital.accionesud.notificaciones.application.port.in.ReintentarEnviosUseCase;
import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ObservabilityEvents;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.ProcessTrace;
import co.edu.udistrital.accionesud.shared.infrastructure.observability.SafeExceptionDiagnostics;
import org.slf4j.MDC;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Objects;

/**
 * Entrada del módulo (SCRUM-51): consume los eventos de dominio que publica
 * {@code PublicadorEventosPort} después del commit y reintenta periódicamente los envíos pendientes.
 */
public class NotificacionesEventosListener {

    private static final Logger log = LoggerFactory.getLogger(NotificacionesEventosListener.class);

    private final ProcesarEventoUseCase procesar;
    private final ReintentarEnviosUseCase reintentar;
    private final boolean reintentoHabilitado;

    public NotificacionesEventosListener(ProcesarEventoUseCase procesar, ReintentarEnviosUseCase reintentar,
                                         boolean reintentoHabilitado) {
        this.procesar = Objects.requireNonNull(procesar);
        this.reintentar = Objects.requireNonNull(reintentar);
        this.reintentoHabilitado = reintentoHabilitado;
    }

    @EventListener
    public void alOcurrir(EventoDominio evento) {
        try (ProcessTrace ignored = MDC.get("traceId") == null
                ? ProcessTrace.begin(evento.metadatos().traceId()) : ProcessTrace.begin(MDC.get("traceId"))) {
            try {
                int creadas = procesar.procesar(evento);
                ObservabilityEvents.processCompleted("procesar_evento_notificacion");
                if (creadas > 0) {
                    log.debug("Evento de dominio procesado; notificaciones creadas: {}", creadas);
                }
            } catch (RuntimeException e) {
                ObservabilityEvents.processFailure("procesar_evento_notificacion", ObservabilityEvents.outcome(e));
                log.error("Falló el procesamiento del evento de dominio; {}", SafeExceptionDiagnostics.forLog(e));
            }
        }
    }

    @Scheduled(fixedDelayString = "${accionesud.notificaciones.reintento.intervalo-ms:30000}",
            initialDelayString = "${accionesud.notificaciones.reintento.intervalo-ms:30000}")
    public void reintentarPendientes() {
        if (!reintentoHabilitado) {
            return;
        }
        try (ProcessTrace ignored = ProcessTrace.begin()) {
            try {
                int intentados = reintentar.reintentarPendientes();
                ObservabilityEvents.processCompleted("reintentar_notificaciones");
            } catch (RuntimeException e) {
                ObservabilityEvents.processFailure("reintentar_notificaciones", ObservabilityEvents.outcome(e));
                log.error("Falló el ciclo de reintento de notificaciones; {}", SafeExceptionDiagnostics.forLog(e));
            }
        }
    }
}
