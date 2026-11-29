package co.edu.udistrital.accionesud.ordenes.infrastructure.config;

import co.edu.udistrital.accionesud.ordenes.application.port.in.LiquidarComisionUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionEnMemoriaAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** SCRUM-45: el caso de uso queda cableado aun sin base de datos (perfil {@code test}). */
@SpringBootTest
@ActiveProfiles("test")
class LiquidarComisionConfiguracionTest {

    @Autowired ApplicationContext contexto;
    @Autowired LiquidarComisionUseCase casoDeUso;
    @Autowired ComisionLiquidacionRepositoryPort repositorio;

    @Test
    void configuracionExisteCasoDeUsoDeLiquidacion() {
        assertThat(casoDeUso).isNotNull();
        assertThat(contexto.getBeansOfType(LiquidarComisionUseCase.class)).hasSize(1);
        assertThat(contexto.getBeansOfType(ComisionLiquidacionRepositoryPort.class)).hasSize(1);
    }

    @Test
    void repositorioEnMemoriaSinBaseDeDatos() {
        assertThat(repositorio).isInstanceOf(ComisionLiquidacionEnMemoriaAdapter.class);
    }
}
