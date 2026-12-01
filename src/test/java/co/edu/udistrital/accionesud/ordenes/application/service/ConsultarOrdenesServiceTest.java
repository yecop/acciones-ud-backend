package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenDetalle;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.OrdenesConsultaEnMemoriaAdapter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConsultarOrdenesServiceTest {

    private static final UUID INVERSIONISTA = UUID.fromString("c50ed483-e20f-4ad7-96c3-4c381ee22fd4");

    private final OrdenesConsultaEnMemoriaAdapter ordenes = new OrdenesConsultaEnMemoriaAdapter();
    private final ConsultarOrdenesService servicio = new ConsultarOrdenesService(ordenes);

    private OrdenResumen orden(UUID id, String estado) {
        return new OrdenResumen(id, "AAPL", LadoOrden.COMPRA, "MARKET", 2, null, null,
                new BigDecimal("100.00"), new BigDecimal("204.00"), estado, false,
                Instant.parse("2026-11-28T12:00:00Z"), Instant.parse("2026-11-28T12:00:00Z"));
    }

    @Test
    void listaLasOrdenesDelUsuarioPaginadas() {
        ordenes.guardar(INVERSIONISTA, orden(UUID.randomUUID(), "PENDIENTE"), List.of());
        ordenes.guardar(INVERSIONISTA, orden(UUID.randomUUID(), "PENDIENTE"), List.of());

        PaginaOrdenes pagina = servicio.listar(INVERSIONISTA,
                new FiltroOrdenes(null, null, null, null, null, 0, 20));

        assertThat(pagina.totalElementos()).isEqualTo(2);
        assertThat(pagina.contenido()).hasSize(2);
    }

    @Test
    void entregaElDetalleConSuHistorial() {
        UUID id = UUID.randomUUID();
        EntradaHistorialOrden creada = new EntradaHistorialOrden("PENDIENTE",
                Instant.parse("2026-11-28T12:00:00Z"), INVERSIONISTA, "Orden creada",
                new BigDecimal("100.00"), null, null, "trace-previo");
        ordenes.guardar(INVERSIONISTA, orden(id, "PENDIENTE"), List.of(creada));

        OrdenDetalle detalle = servicio.detalle(INVERSIONISTA, id);

        assertThat(detalle.resumen().id()).isEqualTo(id);
        assertThat(detalle.historial()).singleElement()
                .extracting(EntradaHistorialOrden::estado).isEqualTo("PENDIENTE");
    }

    @Test
    void detalleDeOrdenInexistenteFalla() {
        assertThatThrownBy(() -> servicio.detalle(INVERSIONISTA, UUID.randomUUID()))
                .isInstanceOf(OrdenNoEncontradaException.class);
    }

    @Test
    void historialDeOrdenAjenaFalla() {
        UUID id = UUID.randomUUID();
        ordenes.guardar(UUID.randomUUID(), orden(id, "PENDIENTE"), List.of());

        assertThatThrownBy(() -> servicio.historial(INVERSIONISTA, id))
                .isInstanceOf(OrdenNoEncontradaException.class);
    }
}
