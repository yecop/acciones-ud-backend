package co.edu.udistrital.accionesud.comisionistas.infrastructure.config;

import co.edu.udistrital.accionesud.comisionistas.application.service.ComisionistasService;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.out.persistence.AccesoComisionistaJdbcAdapter;
import co.edu.udistrital.accionesud.comisionistas.infrastructure.adapter.out.persistence.ComisionistasJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Wiring de comisionistas (SCRUM-52). Necesita base de datos, así que no se crea en el perfil
 * {@code test}; allí el acceso sigue con el adaptador en memoria de SCRUM-33.
 */
@Configuration
@Profile("!test")
public class ComisionistasBeansConfig {

    @Bean
    public ComisionistasService comisionistasService(JdbcTemplate jdbc, TransaccionPort transaccion,
                                                     RegistradorAuditoria auditoria,
                                                     PublicadorEventosPort eventos) {
        return new ComisionistasService(new ComisionistasJdbcAdapter(jdbc), transaccion, auditoria, eventos,
                Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(prefix = "accionesud.integraciones", name = "comisionistas", havingValue = "jdbc")
    public AccesoComisionistaPort accesoComisionistaJdbc(JdbcTemplate jdbc) {
        return new AccesoComisionistaJdbcAdapter(jdbc);
    }
}
