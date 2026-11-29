package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker.BrokerOrdenesInternacionalSimuladoAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** SCRUM-44: el broker internacional solo se activa por propiedad y comparte una sola instancia. */
@SpringBootTest(properties = "accionesud.integraciones.broker=internacional-simulado")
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
    void configuracionSeleccionaElAdaptadorInternacional() {
        assertThat(context.getBeansOfType(BrokerOrdenesPort.class)).hasSize(1);
        assertThat(broker).isInstanceOf(BrokerOrdenesInternacionalSimuladoAdapter.class);
        assertThat(casoUso).isNotNull();
    }

    @Test
    void configuracionUsaUnaSolaInstanciaDelAdaptador() {
        assertThat(broker).isSameAs(adaptador);
        assertThat(ejecuciones).isSameAs(adaptador);
    }

    @Test
    void configuracionNoAnadeCredenciales() {
        Environment entorno = context.getEnvironment();
        assertThat(entorno.getProperty("accionesud.integraciones.broker.api-key")).isNull();
        assertThat(entorno.getProperty("accionesud.integraciones.broker.api-secret")).isNull();
        assertThat(entorno.getProperty("accionesud.integraciones.broker.token")).isNull();
    }
}
