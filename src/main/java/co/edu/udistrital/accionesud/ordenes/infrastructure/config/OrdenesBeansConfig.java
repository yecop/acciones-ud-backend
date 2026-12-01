package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.cuenta.application.port.in.ConsultarSaldoUseCase;
import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarAccionesUseCase;
import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarEstadoMercadoUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ProcesarOrdenesProgramadasUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.LiquidarComisionUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EvaluarOrdenesCondicionalesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesRepositorioPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.EjecucionInternacionalRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PosicionDisponiblePort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.application.service.EjecutarOrdenInternacionalService;
import co.edu.udistrital.accionesud.ordenes.application.service.ProcesarOrdenesProgramadasService;
import co.edu.udistrital.accionesud.ordenes.application.service.LiquidarComisionService;
import co.edu.udistrital.accionesud.ordenes.application.service.EvaluarOrdenesCondicionalesService;
import co.edu.udistrital.accionesud.ordenes.application.service.SimularOrdenService;
import co.edu.udistrital.accionesud.ordenes.application.service.CrearOrdenService;
import co.edu.udistrital.accionesud.ordenes.application.service.ConsultarOrdenesService;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenesJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenProgramadaJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenProgramadaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenesEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler.EvaluarOrdenesCondicionalesScheduler;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.ordenes.domain.service.CalculadoraComision;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker.BrokerOrdenesInternacionalSimuladoAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker.BrokerOrdenesPorMercadoAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros.AvisoCambioParametrosTrasCommitAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler.OrdenesProgramadasScheduler;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.mercado.PrecioSimulacionAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros.ParametrosSistemaJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros.ParametrosSistemaMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.EjecucionInternacionalEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.EjecucionInternacionalJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.PosicionDisponibleEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.PosicionDisponibleJdbcAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.AvisoCambioParametrosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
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

    /** Conecta la administración de parámetros con la caché de {@link ParametrosPort} (SCRUM-48). */
    @Bean
    public AvisoCambioParametrosPort avisoCambioParametros(ParametrosPort parametros) {
        return new AvisoCambioParametrosTrasCommitAdapter(parametros);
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

    @Bean
    public OrdenesRepositorioPort ordenesPort(ObjectProvider<JdbcTemplate> plantillas) {
        JdbcTemplate jdbc = plantillas.getIfUnique();
        return jdbc == null ? new OrdenesEnMemoriaAdapter() : new OrdenesJdbcAdapter(jdbc);
    }

    @Bean
    public OrdenProgramadaPort ordenProgramadaPort(ObjectProvider<JdbcTemplate> plantillas) {
        JdbcTemplate jdbc = plantillas.getIfUnique();
        return jdbc == null ? new OrdenProgramadaEnMemoriaAdapter() : new OrdenProgramadaJdbcAdapter(jdbc);
    }

    @Bean
    public ProcesarOrdenesProgramadasUseCase procesarOrdenesProgramadasUseCase(
            OrdenProgramadaPort ordenes, ConsultarEstadoMercadoUseCase mercados,
            ObjectProvider<EnviarOrdenAlpacaUseCase> alpaca,
            ObjectProvider<EjecutarOrdenInternacionalUseCase> internacional,
            ObjectProvider<BrokerOrdenesPort> broker,
            TransaccionPort transaccion, ObjectProvider<Clock> reloj) {
        return new ProcesarOrdenesProgramadasService(ordenes, mercados, alpaca.getIfAvailable(),
                internacional.getIfAvailable(), broker.getIfAvailable(), transaccion,
                reloj.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    public OrdenesProgramadasScheduler ordenesProgramadasScheduler(
            ProcesarOrdenesProgramadasUseCase casoDeUso) {
        return new OrdenesProgramadasScheduler(casoDeUso);
    }

    @Bean
    public ConsultarOrdenesService consultarOrdenesService(OrdenesRepositorioPort ordenes,
                                                           TransaccionPort transaccion,
                                                           TrazabilidadPort trazabilidad) {
        return new ConsultarOrdenesService(ordenes, transaccion, trazabilidad);
    }

    @Bean
    public CrearOrdenUseCase crearOrdenUseCase(SimularOrdenUseCase simulador, OrdenesPort ordenes,
                                               TransaccionPort transaccion, TrazabilidadPort trazabilidad) {
        return new CrearOrdenService(simulador, ordenes, transaccion, trazabilidad);
    }

    @Bean
    public EvaluarOrdenesCondicionalesUseCase evaluarOrdenesCondicionalesUseCase(
            OrdenesPort ordenes, PrecioSimulacionPort precios, TransaccionPort transaccion,
            TrazabilidadPort trazabilidad, ObjectProvider<Clock> reloj) {
        return new EvaluarOrdenesCondicionalesService(ordenes, precios, transaccion, trazabilidad,
                reloj.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnProperty(prefix = "accionesud.ordenes.condicionales", name = "habilitado",
            havingValue = "true", matchIfMissing = true)
    public EvaluarOrdenesCondicionalesScheduler evaluarOrdenesCondicionalesScheduler(
            EvaluarOrdenesCondicionalesUseCase evaluador) {
        return new EvaluarOrdenesCondicionalesScheduler(evaluador);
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
            CalculadoraComision calculadora,
            TransaccionPort transaccion,
            RegistradorAuditoria auditoria,
            TrazabilidadPort trazabilidad) {
        return new LiquidarComisionService(repositorio, parametros, calculadora,
                transaccion, Clock.systemUTC(), auditoria, trazabilidad);
    }

    // ------------------------------------------------------------------ SCRUM-44

    @Bean
    public EjecucionInternacionalRepositoryPort ejecucionInternacionalRepositoryPort(
            ObjectProvider<JdbcTemplate> plantillas) {
        JdbcTemplate jdbc = plantillas.getIfUnique();
        return jdbc == null ? new EjecucionInternacionalEnMemoriaAdapter()
                : new EjecucionInternacionalJdbcAdapter(jdbc);
    }

    @Bean
    @ConditionalOnProperty(prefix = "accionesud.integraciones", name = "broker-internacional",
            havingValue = "internacional-simulado")
    public BrokerOrdenesInternacionalSimuladoAdapter brokerOrdenesInternacionalSimuladoAdapter(
            PrecioSimulacionPort precios, TrazabilidadPort trazabilidad) {
        return new BrokerOrdenesInternacionalSimuladoAdapter(precios, Clock.systemUTC(), trazabilidad);
    }

    // Un único bean público implementa los dos puertos: NYSE/NASDAQ va al broker de EE. UU.
    // (Alpaca o simulado) y LSE/TSE/ASX al simulador internacional. Ser @Primary evita
    // ambigüedad al inyectar BrokerOrdenesPort o ProveedorEjecucionesSimuladasPort.
    @Bean
    @Primary
    @ConditionalOnProperty(prefix = "accionesud.integraciones", name = "broker-internacional",
            havingValue = "internacional-simulado")
    public BrokerOrdenesPorMercadoAdapter brokerOrdenesPorMercadoAdapter(
            ObjectProvider<BrokerOrdenesPort> candidatos,
            BrokerOrdenesInternacionalSimuladoAdapter internacional,
            PrecioSimulacionPort precios) {
        return new BrokerOrdenesPorMercadoAdapter(candidatos, internacional, internacional, precios);
    }

    @Bean
    @ConditionalOnProperty(prefix = "accionesud.integraciones", name = "broker-internacional",
            havingValue = "internacional-simulado")
    public EjecutarOrdenInternacionalUseCase ejecutarOrdenInternacionalUseCase(
            BrokerOrdenesPort broker, ProveedorEjecucionesSimuladasPort ejecuciones,
            EjecucionInternacionalRepositoryPort repositorio, TransaccionPort transaccion,
            RegistradorAuditoria auditoria, PublicadorEventosPort publicador,
            TrazabilidadPort trazabilidad) {
        return new EjecutarOrdenInternacionalService(broker, ejecuciones, repositorio, transaccion,
                auditoria, publicador, trazabilidad);
    }
}
