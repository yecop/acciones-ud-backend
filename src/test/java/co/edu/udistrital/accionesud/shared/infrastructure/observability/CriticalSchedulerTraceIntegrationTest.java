package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.edu.udistrital.accionesud.auth.application.port.in.ReintentarAltasPendientesUseCase;
import co.edu.udistrital.accionesud.auth.infrastructure.adapter.in.scheduler.AltaPendienteScheduler;
import co.edu.udistrital.accionesud.mercado.application.port.in.ActualizarCotizacionesUseCase;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.scheduler.ActualizadorCotizacionesScheduler;
import co.edu.udistrital.accionesud.notificaciones.application.port.in.ReintentarEnviosUseCase;
import co.edu.udistrital.accionesud.notificaciones.infrastructure.adapter.in.evento.NotificacionesEventosListener;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ReconciliarOrdenesUseCase;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler.ReconciliacionOrdenesScheduler;
import co.edu.udistrital.accionesud.seguimiento.application.port.in.EvaluarAlertasUseCase;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.scheduler.EvaluadorAlertasScheduler;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class CriticalSchedulerTraceIntegrationTest {
    @Test
    void ejecucionesExitosasDeLosSeisJobsTienenTrazaYRestauranMdc() {
        List<String> traces = new ArrayList<>();
        Logger eventLogger = (Logger) LoggerFactory.getLogger("observability.events");
        Level previousLevel = eventLogger.getLevel();
        eventLogger.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> appender = new SnapshotListAppender();
        appender.start();
        eventLogger.addAppender(appender);
        String parentTrace = "00000000-0000-0000-0000-000000000002";
        MDC.put("traceId", parentTrace);
        try {
            ActualizarCotizacionesUseCase quotes = new ActualizarCotizacionesUseCase() {
                @Override public Map<String, ResultadoActualizacion> actualizarEstadosUnidos() { traces.add(MDC.get("traceId")); return Map.of(); }
                @Override public Map<String, ResultadoActualizacion> actualizarInternacionales() { traces.add(MDC.get("traceId")); return Map.of(); }
            };
            ActualizadorCotizacionesScheduler marketScheduler = new ActualizadorCotizacionesScheduler(quotes);
            marketScheduler.estadosUnidos();
            marketScheduler.internacionales();
            new EvaluadorAlertasScheduler(() -> { traces.add(MDC.get("traceId")); return 0; }).evaluar();
            new ReconciliacionOrdenesScheduler(() -> traces.add(MDC.get("traceId"))).reconciliar();
            new AltaPendienteScheduler(max -> { traces.add(MDC.get("traceId")); return 0; }, 5).ejecutar();
            new NotificacionesEventosListener(event -> 0, () -> { traces.add(MDC.get("traceId")); return 0; }, true)
                    .reintentarPendientes();

            assertThat(traces).hasSize(6).doesNotContain(parentTrace).doesNotContainNull();
            traces.forEach(trace -> assertThat(UUID.fromString(trace)).isNotNull());
            assertThat(traces).doesNotHaveDuplicates();
            List<ILoggingEvent> completed = appender.list.stream()
                    .filter(event -> "process.execution.completed".equals(event.getMDCPropertyMap().get("event"))).toList();
            assertThat(completed).hasSize(6);
            assertThat(completed).extracting(event -> event.getMDCPropertyMap().get("traceId"))
                    .containsExactlyInAnyOrderElementsOf(traces);
            assertThat(MDC.get("traceId")).isEqualTo(parentTrace);
        } finally {
            MDC.clear();
            eventLogger.detachAppender(appender);
            appender.stop();
            eventLogger.setLevel(previousLevel);
        }
    }

    @Test
    void seisJobsEmitenFalloCorrelacionadoYRestauranMdc() {
        Logger logger = (Logger) LoggerFactory.getLogger("observability.events");
        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new SnapshotListAppender();
        ListAppender<ILoggingEvent> diagnosticsAppender = new ListAppender<>();
        appender.start();
        diagnosticsAppender.start();
        logger.addAppender(appender);
        rootLogger.addAppender(diagnosticsAppender);
        String parentTrace = "00000000-0000-0000-0000-000000000001";
        MDC.put("traceId", parentTrace);
        try {
            ActualizarCotizacionesUseCase quotes = new ActualizarCotizacionesUseCase() {
                @Override public Map<String, ResultadoActualizacion> actualizarEstadosUnidos() { throw new IllegalStateException("canario externo"); }
                @Override public Map<String, ResultadoActualizacion> actualizarInternacionales() { throw new IllegalStateException("canario externo"); }
            };
            new ActualizadorCotizacionesScheduler(quotes).estadosUnidos();
            new ActualizadorCotizacionesScheduler(quotes).internacionales();

            EvaluarAlertasUseCase alerts = () -> { throw new IllegalStateException("canario externo"); };
            new EvaluadorAlertasScheduler(alerts).evaluar();

            ReconciliarOrdenesUseCase orders = () -> { throw new IllegalStateException("canario externo"); };
            new ReconciliacionOrdenesScheduler(orders).reconciliar();

            ReintentarAltasPendientesUseCase signups = max -> { throw new IllegalStateException("canario externo"); };
            new AltaPendienteScheduler(signups, 5).ejecutar();

            ReintentarEnviosUseCase notifications = () -> { throw new IllegalStateException("canario externo"); };
            new NotificacionesEventosListener(event -> 0, notifications, true).reintentarPendientes();

            List<ILoggingEvent> failures = appender.list.stream()
                    .filter(e -> "process.execution.failed".equals(e.getMDCPropertyMap().get("event"))).toList();
            assertThat(failures).hasSize(6);
            assertThat(failures).extracting(e -> e.getMDCPropertyMap().get("operation"))
                    .containsExactlyInAnyOrder("actualizar_cotizaciones_us", "actualizar_cotizaciones_internacionales",
                            "evaluar_alertas", "reconciliar_ordenes_alpaca", "reintentar_altas_pendientes",
                            "reintentar_notificaciones");
            failures.forEach(e -> {
                assertThat(UUID.fromString(e.getMDCPropertyMap().get("traceId"))).isNotNull();
                assertThat(e.getMDCPropertyMap().get("traceId")).isNotEqualTo(parentTrace);
                assertThat(e.getMDCPropertyMap().get("outcome")).isEqualTo("unexpected_error");
                assertThat(e.getThrowableProxy()).isNull();
                assertThat(e.getFormattedMessage()).doesNotContain("canario externo");
            });
            List<ILoggingEvent> diagnosticLogs = diagnosticsAppender.list.stream()
                    .filter(event -> !"observability.events".equals(event.getLoggerName())
                            && event.getFormattedMessage().contains("errorType=java.lang.IllegalStateException"))
                    .toList();
            assertThat(diagnosticLogs).hasSize(6).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).contains("stackFrames=[")
                        .doesNotContain("canario externo");
                assertThat(event.getThrowableProxy()).isNull();
            });
            assertThat(MDC.get("traceId")).isEqualTo(parentTrace);
        } finally {
            MDC.clear();
            logger.detachAppender(appender);
            rootLogger.detachAppender(diagnosticsAppender);
            appender.stop();
            diagnosticsAppender.stop();
        }
    }

    /** Snapshot MDC at log time; Logback events otherwise resolve it lazily after ProcessTrace closes. */
    private static final class SnapshotListAppender extends ListAppender<ILoggingEvent> {
        @Override protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    }
}
