package co.edu.udistrital.accionesud.mercado.infrastructure.config;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarRestriccionesUseCase;
import co.edu.udistrital.accionesud.mercado.application.port.in.GestionarConfiguracionMercadoUseCase;
import co.edu.udistrital.accionesud.mercado.application.service.ConsultarRestriccionesService;
import co.edu.udistrital.accionesud.mercado.application.service.ConfiguracionMercadoService;
import co.edu.udistrital.accionesud.mercado.application.service.MercadoService;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ConfiguracionMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.MercadoCatalogoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ProveedorDatosMercadoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RestriccionesMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Configuración de wiring del módulo de mercados.
 *
 * <p>Ensambla el servicio de aplicación (que es tecnología-agnóstico) con los
 * adaptadores de salida mediante inyección de dependencias.</p>
 */
@Configuration
@EnableConfigurationProperties(MercadosProperties.class)
public class MercadoBeansConfig {

    @Bean
    public MercadoService mercadoService(MercadoCatalogoPort catalogo,
                                         RelojPort reloj,
                                         List<ProveedorDatosMercadoPort> proveedores) {
        return new MercadoService(catalogo, reloj, proveedores);
    }

    @Bean
    public GestionarConfiguracionMercadoUseCase gestionarConfiguracionMercado(
            MercadoCatalogoPort catalogo,
            ConfiguracionMercadoRepositoryPort repositorio,
            TransaccionPort transaccion,
            RegistradorAuditoria auditoria) {
        return new ConfiguracionMercadoService(catalogo, repositorio, transaccion, auditoria);
    }

    @Bean
    public ConsultarRestriccionesUseCase consultarRestricciones(
            RestriccionesMercadoRepositoryPort repositorio) {
        return new ConsultarRestriccionesService(repositorio);
    }
}
