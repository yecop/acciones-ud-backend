package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCondicionalPendiente;
import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesCondicionalesPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class EvaluarOrdenesCondicionalesServiceTest {
    private static final Instant AHORA = Instant.parse("2026-12-01T15:00:00Z");
    private static final UUID ORDEN = UUID.fromString("718895ce-e0a4-4cd4-862b-9e49eaee7d51");

    @Test
    void activaUnaSolaVezCuandoStopLossDeCompraAlcanzaElPrecio() {
        var orden = new OrdenCondicionalPendiente(ORDEN, "AAPL", LadoOrden.COMPRA,
                TipoOrden.STOP_LOSS, new BigDecimal("180.00"));
        var repositorio = new RepositorioFalso(orden);
        PrecioSimulacionPort precios = (ticker, obligatoria) -> precio(new BigDecimal("181.00"), false, true);
        var servicio = servicio(repositorio, precios);

        assertThat(servicio.evaluar()).isEqualTo(1);
        assertThat(servicio.evaluar()).isZero();
        assertThat(repositorio.intentos).isEqualTo(2);
        assertThat(repositorio.activaciones).isEqualTo(1);
    }

    @Test
    void noActivaConCotizacionDesactualizadaOCuandoMercadoEstaCerrado() {
        var orden = new OrdenCondicionalPendiente(ORDEN, "AAPL", LadoOrden.COMPRA,
                TipoOrden.STOP_LOSS, new BigDecimal("180.00"));
        var repositorio = new RepositorioFalso(orden);
        var servicioDesactualizado = servicio(repositorio,
                (ticker, obligatoria) -> precio(new BigDecimal("181.00"), true, true));
        var servicioCerrado = servicio(repositorio,
                (ticker, obligatoria) -> precio(new BigDecimal("181.00"), false, false));

        assertThat(servicioDesactualizado.evaluar()).isZero();
        assertThat(servicioCerrado.evaluar()).isZero();
        assertThat(repositorio.activaciones).isZero();
    }

    private static EvaluarOrdenesCondicionalesService servicio(OrdenesCondicionalesPort repositorio,
                                                                PrecioSimulacionPort precios) {
        TransaccionPort transaccion = new TransaccionPort() {
            @Override public <T> T enTransaccion(java.util.function.Supplier<T> trabajo) { return trabajo.get(); }
        };
        return new EvaluarOrdenesCondicionalesService(repositorio, precios, transaccion,
                () -> "trace-scrum40", Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    private static PrecioSimulacion precio(BigDecimal valor, boolean desactualizada, boolean abierto) {
        return new PrecioSimulacion("AAPL", "NASDAQ", valor, AHORA.minusSeconds(1), desactualizada,
                null, null, abierto, null);
    }

    private static final class RepositorioFalso implements OrdenesCondicionalesPort {
        private final OrdenCondicionalPendiente orden;
        private final AtomicBoolean activada = new AtomicBoolean();
        private int intentos;
        private int activaciones;

        private RepositorioFalso(OrdenCondicionalPendiente orden) { this.orden = orden; }

        @Override public List<OrdenCondicionalPendiente> buscarPendientesCondicionales() {
            return List.of(orden); // Simula dos evaluadores que ya leyeron la misma orden pendiente.
        }

        @Override public boolean activarSiPendiente(UUID ordenId, BigDecimal precio, Instant observadoEn,
                                                    String traceId, String motivo) {
            intentos++;
            boolean actualizada = activada.compareAndSet(false, true);
            if (actualizada) activaciones++;
            return actualizada;
        }
    }
}
