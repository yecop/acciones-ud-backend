package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ReconciliarOrdenesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorFillsPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.SingleFlightPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.TrazabilidadWorkerPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.UltimoEstadoPort;
import co.edu.udistrital.accionesud.ordenes.application.service.EnviarOrdenAlpacaService;
import co.edu.udistrital.accionesud.ordenes.application.service.ReconciliarOrdenesService;
import co.edu.udistrital.accionesud.ordenes.application.service.SincronizadorOrdenesService;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.scheduler.ReconciliacionOrdenesScheduler;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca.AlpacaOrdenesAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.alpaca.AlpacaOrdenesProperties;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenAlpacaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenAlpacaJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.SingleFlightJdbcAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.SingleFlightLocalAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.trazabilidad.TrazabilidadWorkerAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

/**
 * Wiring del adaptador de órdenes de Alpaca (SCRUM-43). El puerto compartido NO cambia: se
 * sustituye el bean simulado por este cuando {@code accionesud.integraciones.broker=alpaca}; sin esa
 * propiedad el simulado sigue activo ({@code matchIfMissing=true}).
 */
@Configuration
@ConditionalOnProperty(prefix = "accionesud.integraciones", name = "broker", havingValue = "alpaca")
@EnableConfigurationProperties(AlpacaOrdenesProperties.class)
public class AlpacaOrdenesBeansConfig {

    private static final Logger log = LoggerFactory.getLogger(AlpacaOrdenesBeansConfig.class);
    private static final String PREFIJO = "accionesud.integraciones.alpaca-ordenes";

    @Bean
    public OrdenAlpacaRepositoryPort ordenAlpacaRepository(ObjectProvider<JdbcTemplate> jdbc,
                                                            ObjectProvider<Clock> reloj) {
        Clock clock = reloj.getIfAvailable(() -> Clock.systemUTC());
        if (jdbc.getIfUnique() != null) {
            return new OrdenAlpacaJdbcAdapter(jdbc.getIfUnique(), clock);
        }
        log.warn("Sin base de datos: el repositorio de órdenes Alpaca es en memoria");
        return new OrdenAlpacaEnMemoriaAdapter(clock);
    }

    @Bean
    public SingleFlightPort singleFlightAlpaca(ObjectProvider<JdbcTemplate> jdbc) {
        if (jdbc.getIfUnique() != null) {
            return new SingleFlightJdbcAdapter(jdbc.getIfUnique());
        }
        return new SingleFlightLocalAdapter();
    }

    @Bean
    public TrazabilidadWorkerPort trazabilidadWorkerAlpaca() {
        return new TrazabilidadWorkerAdapter();
    }

    @Bean
    @Primary
    public AlpacaOrdenesAdapter alpacaOrdenesAdapter(AlpacaOrdenesProperties config, ObjectMapper json,
                                                     OrdenAlpacaRepositoryPort ordenes,
                                                     SingleFlightPort singleFlight,
                                                     RegistradorAuditoria auditoria,
                                                     ObjectProvider<Clock> reloj) {
        // [C10-MAYOR] Validación temprana; el mensaje nunca imprime la URL ni sus credenciales.
        config.validar();
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.getTimeoutMs()))
                .build();
        AlpacaOrdenesAdapter.Espera espera = duracion -> Thread.sleep(duracion.toMillis());
        Clock clock = reloj.getIfAvailable(() -> Clock.systemUTC());
        log.info("Adaptador Alpaca de órdenes activo: reenvio-incierto={}", config.isReenvioIncierto());
        return new AlpacaOrdenesAdapter(http, json, config, clock, espera, singleFlight, ordenes, auditoria);
    }

    // El adaptador es el BrokerOrdenesPort. Los otros dos puertos se entregan como delegados
    // funcionales: cada bean implementa un solo puerto, así no hay ambigüedad al inyectarlos.
    @Bean
    public ProveedorFillsPort proveedorFillsAlpaca(
            @Qualifier("alpacaOrdenesAdapter") AlpacaOrdenesAdapter adaptador) {
        return adaptador::consultarFills;
    }

    @Bean
    public UltimoEstadoPort ultimoEstadoAlpaca(
            @Qualifier("alpacaOrdenesAdapter") AlpacaOrdenesAdapter adaptador) {
        return adaptador::ultimoEstado;
    }

    @Bean
    public SincronizadorOrdenesService sincronizadorOrdenesAlpaca(OrdenAlpacaRepositoryPort ordenes,
                                                                   PublicadorEventosPort eventos,
                                                                   RegistradorAuditoria auditoria,
                                                                   TrazabilidadPort trazabilidad,
                                                                   ObjectProvider<Clock> reloj) {
        return new SincronizadorOrdenesService(ordenes, eventos, auditoria, trazabilidad,
                reloj.getIfAvailable(() -> Clock.systemUTC()));
    }

    @Bean
    public EnviarOrdenAlpacaUseCase enviarOrdenAlpaca(TransaccionPort transaccion,
                                                      OrdenAlpacaRepositoryPort ordenes,
                                                      BrokerOrdenesPort broker,
                                                      ProveedorFillsPort proveedorFills,
                                                      UltimoEstadoPort ultimoEstado,
                                                      SincronizadorOrdenesService sincronizador,
                                                      PublicadorEventosPort eventos,
                                                      RegistradorAuditoria auditoria,
                                                      TrazabilidadPort trazabilidad,
                                                      ObjectProvider<Clock> reloj) {
        return new EnviarOrdenAlpacaService(transaccion, ordenes, broker, proveedorFills, ultimoEstado,
                sincronizador, eventos, auditoria, trazabilidad, reloj.getIfAvailable(() -> Clock.systemUTC()));
    }

    @Bean
    public ReconciliarOrdenesUseCase reconciliarOrdenesAlpaca(TransaccionPort transaccion,
                                                              OrdenAlpacaRepositoryPort ordenes,
                                                              BrokerOrdenesPort broker,
                                                              ProveedorFillsPort proveedorFills,
                                                              UltimoEstadoPort ultimoEstado,
                                                              PublicadorEventosPort eventos,
                                                              RegistroAuditoriaPort registroAuditoria,
                                                              TrazabilidadWorkerPort trazabilidadWorker,
                                                              ObjectProvider<Clock> reloj) {
        return new ReconciliarOrdenesService(transaccion, ordenes, broker, proveedorFills, ultimoEstado,
                eventos, registroAuditoria, trazabilidadWorker, reloj.getIfAvailable(() -> Clock.systemUTC()));
    }

    @Bean
    @ConditionalOnProperty(prefix = PREFIJO + ".reconciliacion", name = "habilitado",
            havingValue = "true", matchIfMissing = true)
    public ReconciliacionOrdenesScheduler reconciliacionOrdenesScheduler(ReconciliarOrdenesUseCase casoDeUso) {
        return new ReconciliacionOrdenesScheduler(casoDeUso);
    }
}
