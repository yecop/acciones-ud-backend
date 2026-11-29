package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.cuenta.application.port.in.ConsultarSaldoUseCase;
import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarAccionesUseCase;
import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarEstadoMercadoUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.LiquidarComisionUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PosicionDisponiblePort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.application.service.LiquidarComisionService;
import co.edu.udistrital.accionesud.ordenes.application.service.SimularOrdenService;
import co.edu.udistrital.accionesud.ordenes.domain.service.CalculadoraComision;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.mercado.PrecioSimulacionAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros.ParametrosSistemaJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros.ParametrosSistemaMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.PosicionDisponibleEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.PosicionDisponibleJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;

@Configuration
public class OrdenesBeansConfig {

    @Bean
    public CalculadoraComision calculadoraComision() {
        return new CalculadoraComision();
    }

    @Bean
    public PrecioSimulacionPort precioSimulacionPort(ConsultarAccionesUseCase acciones,
                                                     ConsultarEstadoMercadoUseCase mercados) {
        return new PrecioSimulacionAdapter(acciones, mercados);
    }

    @Bean
    public ParametrosPort parametrosPort(ObjectProvider<JdbcTemplate> plantillas) {
        JdbcTemplate jdbc = plantillas.getIfUnique();
        return jdbc == null ? new ParametrosSistemaMemoriaAdapter()
                : new ParametrosSistemaJdbcAdapter(jdbc, Clock.systemUTC(), Duration.ofSeconds(30));
    }

    @Bean
    public PosicionDisponiblePort posicionDisponiblePort(ObjectProvider<JdbcTemplate> plantillas) {
        JdbcTemplate jdbc = plantillas.getIfUnique();
        return jdbc == null ? new PosicionDisponibleEnMemoriaAdapter() : new PosicionDisponibleJdbcAdapter(jdbc);
    }

    @Bean
    public SimularOrdenUseCase simularOrdenUseCase(PrecioSimulacionPort precios,
                                                   ParametrosPort parametros,
                                                   ConsultarSaldoUseCase saldos,
                                                   CalculadoraComision calculadora,
                                                   PosicionDisponiblePort posiciones) {
        return new SimularOrdenService(precios, parametros, saldos, calculadora, posiciones);
    }

    // ------------------------------------------------------------------ SCRUM-45

    @Bean
    public ComisionLiquidacionRepositoryPort comisionLiquidacionRepositoryPort(
            ObjectProvider<JdbcTemplate> plantillas) {
        JdbcTemplate jdbc = plantillas.getIfUnique();
        return jdbc == null ? new ComisionLiquidacionEnMemoriaAdapter()
                : new ComisionLiquidacionJdbcAdapter(jdbc);
    }

    @Bean
    public LiquidarComisionUseCase liquidarComisionUseCase(
            ComisionLiquidacionRepositoryPort repositorio,
            ParametrosPort parametros,
            AccesoComisionistaPort accesoComisionista,
            CalculadoraComision calculadora,
            TransaccionPort transaccion,
            RegistradorAuditoria auditoria,
            TrazabilidadPort trazabilidad) {
        return new LiquidarComisionService(repositorio, parametros, accesoComisionista, calculadora,
                transaccion, Clock.systemUTC(), auditoria, trazabilidad);
    }
}
