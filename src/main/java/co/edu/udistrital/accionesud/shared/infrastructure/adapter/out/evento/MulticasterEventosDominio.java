package co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.evento;

import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.SimpleApplicationEventMulticaster;
import org.springframework.core.ResolvableType;

/**
 * Entrega cada evento de dominio a todos sus consumidores aunque alguno falle (SCRUM-58).
 *
 * <p>Con el multicaster por defecto, la excepción de un consumidor corta la entrega y los que
 * siguen (por ejemplo, notificaciones) nunca reciben el evento. Aquí cada consumidor se aísla: si
 * falla se registra el error y se sigue con el siguiente. Los eventos del framework mantienen el
 * comportamiento normal.</p>
 */
public class MulticasterEventosDominio extends SimpleApplicationEventMulticaster {

    private static final Logger log = LoggerFactory.getLogger(MulticasterEventosDominio.class);

    public MulticasterEventosDominio(BeanFactory beanFactory) {
        super(beanFactory);
    }

    @Override
    public void multicastEvent(ApplicationEvent event, ResolvableType eventType) {
        if (!(event instanceof PayloadApplicationEvent<?> payload) || !(payload.getPayload() instanceof EventoDominio dominio)) {
            super.multicastEvent(event, eventType);
            return;
        }
        ResolvableType tipo = eventType != null ? eventType : ResolvableType.forInstance(event);
        for (ApplicationListener<?> consumidor : getApplicationListeners(event, tipo)) {
            try {
                invokeListener(consumidor, event);
            } catch (RuntimeException e) {
                log.error("Un consumidor falló al procesar el evento {} ({}, traceId={}); los demás sí lo reciben",
                        dominio.tipo(), dominio.metadatos().id(), dominio.metadatos().traceId(), e);
            }
        }
    }
}
