package co.edu.udistrital.accionesud.auditoria.infrastructure.config;

import co.edu.udistrital.accionesud.auditoria.application.port.out.EventoAuditoriaRepositoryPort;
import co.edu.udistrital.accionesud.auditoria.application.service.AuditoriaService;
import co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.out.persistencia.EventoAuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.out.persistencia.EventoAuditoriaJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wiring de la consulta de auditoría (SCRUM-42).
 *
 * <ul>
 *   <li>Con base de datos: lee {@code auditoria_evento} con filtros, conteo y paginación.</li>
 *   <li>Sin base de datos (perfil {@code test}): reutiliza los registros del adaptador en memoria
 *   compartido, respetando el mismo contrato.</li>
 * </ul>
 */
@Configuration
public class AuditoriaBeansConfig {

    private static final Logger log = LoggerFactory.getLogger(AuditoriaBeansConfig.class);

    @Bean
    public EventoAuditoriaRepositoryPort eventoAuditoriaRepositoryPort(
            ObjectProvider<JdbcTemplate> jdbc, RegistroAuditoriaPort registroAuditoria) {
        JdbcTemplate plantilla = jdbc.getIfUnique();
        if (plantilla != null) {
            return new EventoAuditoriaJdbcAdapter(plantilla);
        }
        if (registroAuditoria instanceof AuditoriaEnMemoriaAdapter memoria) {
            log.info("Sin base de datos: la consulta de auditoría lee del adaptador en memoria");
            return new EventoAuditoriaEnMemoriaAdapter(memoria);
        }
        throw new IllegalStateException(
                "La consulta de auditoría necesita PostgreSQL o el adaptador de auditoría en memoria");
    }

    @Bean
    public AuditoriaService auditoriaService(EventoAuditoriaRepositoryPort eventos) {
        return new AuditoriaService(eventos);
    }
}
