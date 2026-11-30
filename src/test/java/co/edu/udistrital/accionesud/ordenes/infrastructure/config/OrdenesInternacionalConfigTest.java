package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker.BrokerOrdenesInternacionalSimuladoAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker.BrokerOrdenesPorMercadoAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.broker.BrokerOrdenesSimuladoAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** SCRUM-44: el lado internacional se activa por su propia propiedad y enruta por mercado. */
@SpringBootTest(properties = "accionesud.integraciones.broker-internacional=internacional-simulado")
@ActiveProfiles("test")
class OrdenesInternacionalConfigTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private BrokerOrdenesPort broker;

    @Autowired
    private ProveedorEjecucionesSimuladasPort ejecuciones;

    @Autowired
    private BrokerOrdenesInternacionalSimuladoAdapter adaptador;

    @Autowired
    private EjecutarOrdenInternacionalUseCase casoUso;

    @Test
    void configuracionSeleccionaElRouterConUnDelegadoPorLado() {
        assertThat(broker).isInstanceOf(BrokerOrdenesPorMercadoAdapter.class);
        assertThat(context.getBeansOfType(BrokerOrdenesPort.class).values())
                .hasSize(3)
                .contains(broker, adaptador);
        assertThat(context.getBeansOfType(BrokerOrdenesSimuladoAdapter.class)).hasSize(1);
        assertThat(casoUso).isNotNull();
    }

    @Test
    void configuracionUsaUnaSolaInstanciaDelRouterParaAmbosPuertos() {
        assertThat(broker).isSameAs(ejecuciones);
        assertThat(context.getBean(BrokerOrdenesPorMercadoAdapter.class)).isSameAs(broker);
    }

    @Test
    void configuracionNoAnadeCredenciales() {
        Environment entorno = context.getEnvironment();
        assertThat(entorno.getProperty("accionesud.integraciones.broker.api-key")).isNull();
        assertThat(entorno.getProperty("accionesud.integraciones.broker.api-secret")).isNull();
        assertThat(entorno.getProperty("accionesud.integraciones.broker.token")).isNull();
    }
}
