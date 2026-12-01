package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros;

import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AvisoCambioParametrosTrasCommitAdapterTest {

    private final AtomicInteger invalidaciones = new AtomicInteger();
    private final ParametrosPort parametros = new ParametrosPort() {
        @Override
        public Optional<BigDecimal> obtenerDecimal(String clave) {
            return Optional.empty();
        }

        @Override
        public void invalidar() {
            invalidaciones.incrementAndGet();
        }
    };
    private final AvisoCambioParametrosTrasCommitAdapter aviso =
            new AvisoCambioParametrosTrasCommitAdapter(parametros);
    private final TransaccionLocalAdapter transaccion = new TransaccionLocalAdapter();

    @AfterEach
    void sinSincronizacionesColgadas() {
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    }

    @Test
    void invalidaDespuesDelCommit() {
        transaccion.enTransaccion(() -> {
            aviso.parametroActualizado("comision.porcentaje");
            assertThat(invalidaciones).hasValue(0);
        });

        assertThat(invalidaciones).hasValue(1);
    }

    @Test
    void noInvalidaSiLaTransaccionHaceRollback() {
        assertThatThrownBy(() -> transaccion.enTransaccion(() -> {
            aviso.parametroActualizado("comision.porcentaje");
            throw new IllegalStateException("fallo antes del commit");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(invalidaciones).hasValue(0);
    }

    @Test
    void sinTransaccionInvalidaDeInmediato() {
        aviso.parametroActualizado("comision.porcentaje");

        assertThat(invalidaciones).hasValue(1);
    }
}
