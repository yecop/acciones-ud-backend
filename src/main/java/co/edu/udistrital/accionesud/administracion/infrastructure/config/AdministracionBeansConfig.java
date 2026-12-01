package co.edu.udistrital.accionesud.administracion.infrastructure.config;

import co.edu.udistrital.accionesud.administracion.application.service.AdministracionService;
import co.edu.udistrital.accionesud.administracion.domain.port.out.AdministracionRepositoryPort;
import co.edu.udistrital.accionesud.shared.application.port.out.AvisoCambioParametrosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** Ensambla la administración de roles, certificaciones y parámetros (SCRUM-48). */
@Configuration
public class AdministracionBeansConfig {

    @Bean
    public AdministracionService administracionService(
            AdministracionRepositoryPort repositorio,
            TransaccionPort transaccion,
            RegistradorAuditoria auditoria,
            AvisoCambioParametrosPort avisoParametros) {
        return new AdministracionService(repositorio, transaccion, auditoria, avisoParametros,
                Clock.systemUTC());
    }
}
