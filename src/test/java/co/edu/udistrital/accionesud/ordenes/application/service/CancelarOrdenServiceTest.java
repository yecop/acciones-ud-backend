package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoCancelableException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenesConsultaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CancelarOrdenServiceTest {

    private static final UUID INVERSIONISTA = UUID.fromString("c50ed483-e20f-4ad7-96c3-4c381ee22fd4");
    private static final UUID ACTOR = INVERSIONISTA;

    private final OrdenesConsultaEnMemoriaAdapter ordenes = new OrdenesConsultaEnMemoriaAdapter();
    private final TrazabilidadPort trazabilidad = () -> "trace-prueba";
    private final TransaccionPort transaccion = new TransaccionPort() {
        @Override public <T> T enTransaccion(java.util.function.Supplier<T> trabajo) { return trabajo.get(); }
    };
    private final CancelarOrdenService servicio =
            new CancelarOrdenService(ordenes, transaccion, trazabilidad);

    @BeforeEach
    void preparar() {
        // Deja vacío el adaptador; cada prueba precarga la orden que necesita.
    }

    private OrdenResumen orden(UUID id, String estado, LadoOrden lado) {
        return new OrdenResumen(id, "AAPL", lado, "MARKET", 2, null, null, new BigDecimal("100.00"),
                new BigDecimal("204.00"), estado, false, Instant.parse("2026-11-28T12:00:00Z"),
                Instant.parse("2026-11-28T12:00:00Z"));
    }

    @Test
    void cancelaOrdenPendienteYRegistraHistorialConMotivo() {
        UUID id = UUID.randomUUID();
        ordenes.guardar(INVERSIONISTA, orden(id, "PENDIENTE", LadoOrden.COMPRA), List.of());

        OrdenDetalle detalle = servicio.cancelar(INVERSIONISTA, ACTOR, id);

        assertThat(detalle.resumen().estado()).isEqualTo("CANCELADA");
        assertThat(detalle.historial()).singleElement()
                .satisfies(entrada -> {
                    assertThat(entrada.estado()).isEqualTo("CANCELADA");
                    assertThat(entrada.motivo()).isEqualTo("Cancelada por el usuario");
                    assertThat(entrada.cambiadoPorId()).isEqualTo(ACTOR);
                    assertThat(entrada.traceId()).isEqualTo("trace-prueba");
                });
    }

    @Test
    void cancelaOrdenEnRevision() {
        UUID id = UUID.randomUUID();
        ordenes.guardar(INVERSIONISTA, orden(id, "EN_REVISION", LadoOrden.VENTA), List.of());

        OrdenDetalle detalle = servicio.cancelar(INVERSIONISTA, ACTOR, id);

        assertThat(detalle.resumen().estado()).isEqualTo("CANCELADA");
    }

    @Test
    void rechazaEstadosNoCancelables() {
        UUID id = UUID.randomUUID();
        ordenes.guardar(INVERSIONISTA, orden(id, "EN_EJECUCION", LadoOrden.COMPRA), List.of());

        assertThatThrownBy(() -> servicio.cancelar(INVERSIONISTA, ACTOR, id))
                .isInstanceOf(OrdenNoCancelableException.class);
        assertThat(ordenes.buscarPorId(INVERSIONISTA, id).orElseThrow().estado()).isEqualTo("EN_EJECUCION");
    }

    @Test
    void fallaCuandoLaOrdenNoEsDelUsuario() {
        UUID id = UUID.randomUUID();
        ordenes.guardar(UUID.randomUUID(), orden(id, "PENDIENTE", LadoOrden.COMPRA), List.of());

        assertThatThrownBy(() -> servicio.cancelar(INVERSIONISTA, ACTOR, id))
                .isInstanceOf(OrdenNoEncontradaException.class);
    }

    @Test
    void preservaElHistorialPrevioAlCancelar() {
        UUID id = UUID.randomUUID();
        EntradaHistorialOrden creada = new EntradaHistorialOrden("PENDIENTE",
                Instant.parse("2026-11-28T12:00:00Z"), ACTOR, "Orden creada", new BigDecimal("100.00"),
                null, null, "trace-previo");
        ordenes.guardar(INVERSIONISTA, orden(id, "PENDIENTE", LadoOrden.COMPRA), List.of(creada));

        OrdenDetalle detalle = servicio.cancelar(INVERSIONISTA, ACTOR, id);

        assertThat(detalle.historial()).hasSize(2);
        assertThat(detalle.historial().get(0).estado()).isEqualTo("PENDIENTE");
        assertThat(detalle.historial().get(1).estado()).isEqualTo("CANCELADA");
    }
}
