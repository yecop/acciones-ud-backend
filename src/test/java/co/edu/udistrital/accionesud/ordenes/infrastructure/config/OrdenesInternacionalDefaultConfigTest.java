package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.broker.BrokerOrdenesSimuladoAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** SCRUM-44: sin la propiedad, el broker simulado sigue siendo el único bean activo. */
@SpringBootTest
@ActiveProfiles("test")
class OrdenesInternacionalDefaultConfigTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private BrokerOrdenesPort broker;

    @Test
    void configuracionMantieneElBrokerSimuladoPorDefecto() {
        assertThat(context.getBeansOfType(BrokerOrdenesPort.class)).hasSize(1);
        assertThat(broker).isInstanceOf(BrokerOrdenesSimuladoAdapter.class);
        assertThat(context.getBeansOfType(ProveedorEjecucionesSimuladasPort.class)).isEmpty();
        assertThat(context.getBeansOfType(EjecutarOrdenInternacionalUseCase.class)).isEmpty();
    }
}
