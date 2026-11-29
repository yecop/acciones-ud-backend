package co.edu.udistrital.accionesud.seguimiento.infrastructure.config;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarAccionesUseCase;
import co.edu.udistrital.accionesud.seguimiento.application.service.SeguimientoService;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.out.mercado.CatalogoPreciosAdapter;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.out.persistence.SeguimientoJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoPremiumPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/** Wiring de watchlist y alertas (SCRUM-55). Necesita base de datos: no se crea en el perfil {@code test}. */
@Configuration
@Profile("!test")
public class SeguimientoBeansConfig {

    @Bean
    public SeguimientoService seguimientoService(JdbcTemplate jdbc, ConsultarAccionesUseCase acciones,
                                                 AccesoPremiumPort premium, TransaccionPort transaccion,
                                                 RegistradorAuditoria auditoria, PublicadorEventosPort eventos) {
        return new SeguimientoService(new SeguimientoJdbcAdapter(jdbc), new CatalogoPreciosAdapter(acciones), premium,
                transaccion, auditoria, eventos, Clock.systemUTC());
    }
}
