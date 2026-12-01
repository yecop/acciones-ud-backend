package co.edu.udistrital.accionesud.propuestas.infrastructure.config;

import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.propuestas.application.service.PropuestasService;
import co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.scheduler.VencimientoPropuestasScheduler;
import co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.out.persistence.PropuestasJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/** Wiring de propuestas (SCRUM-53). Necesita base de datos, así que no se crea en el perfil {@code test}. */
@Configuration
@Profile("!test")
public class PropuestasBeansConfig {

    @Bean
    public PropuestasService propuestasService(JdbcTemplate jdbc, CrearOrdenUseCase crearOrden,
                                               AccesoComisionistaPort acceso, TransaccionPort transaccion,
                                               RegistradorAuditoria auditoria) {
        return new PropuestasService(new PropuestasJdbcAdapter(jdbc), crearOrden, acceso, transaccion, auditoria,
                Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(prefix = "accionesud.propuestas.vencimiento", name = "habilitado",
            havingValue = "true", matchIfMissing = true)
    public VencimientoPropuestasScheduler vencimientoPropuestasScheduler(
            PropuestasService propuestas,
            @Value("${accionesud.propuestas.vencimiento.maximo-por-ciclo:100}") int maximoPorCiclo) {
        return new VencimientoPropuestasScheduler(propuestas, maximoPorCiclo);
    }
}
