package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.dto.SimulacionOrden;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionCalculada;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CrearOrdenServiceTest {
    private static final UUID USUARIO = UUID.fromString("c50ed483-e20f-4ad7-96c3-4c381ee22fd4");
    private final SimularOrdenUseCase simulador = mock(SimularOrdenUseCase.class);
    private final OrdenesPort ordenes = mock(OrdenesPort.class);
    private final TrazabilidadPort trazabilidad = () -> "trace-prueba";
    private final TransaccionPort transaccion = new TransaccionPort() {
        @Override public <T> T enTransaccion(java.util.function.Supplier<T> trabajo) { return trabajo.get(); }
    };
    private final CrearOrdenService servicio = new CrearOrdenService(simulador, ordenes, transaccion, trazabilidad);

    @BeforeEach
    void preparar() {
        when(ordenes.buscarPorClave(any(), anyString(), anyString())).thenReturn(Optional.empty());
        when(simulador.simular(any(), anyString(), any(), any(), anyInt(), any(), any(), anyBoolean()))
                .thenReturn(simulacion(true));
    }

    @Test
    void creaOrdenMarketConSimulacionYDelegacionTransaccional() {
        OrdenCreada creada = new OrdenCreada(UUID.randomUUID(), "PENDIENTE", Instant.now(), false);
        when(ordenes.crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any())).thenReturn(creada);

        var resultado = servicio.crear(USUARIO, USUARIO, "aapl", LadoOrden.COMPRA, null,
                TipoOrden.MARKET, 2, null, null, "clave-1", false, false);

        assertThat(resultado.id()).isEqualTo(creada.id());
        verify(ordenes).crear(any(), any(), org.mockito.ArgumentMatchers.eq("AAPL"), any(), any(),
                anyInt(), any(), any(), any(), any(), any(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq("trace-prueba"), any(), anyBoolean(), any());
    }

    @Test
    void repeticionIdempotenteNoVuelveASimularNiReservar() {
        // El repositorio devuelve la orden existente con la huella de esta solicitud.
        when(ordenes.buscarPorClave(org.mockito.ArgumentMatchers.eq(USUARIO), org.mockito.ArgumentMatchers.eq("clave-1"),
                anyString())).thenAnswer(inv -> Optional.of(new OrdenCreada(UUID.randomUUID(), "PENDIENTE",
                        Instant.now(), true)));

        var resultado = servicio.crear(USUARIO, USUARIO, "AAPL", LadoOrden.COMPRA, null,
                TipoOrden.MARKET, 2, null, null, "clave-1", false, false);

        assertThat(resultado.repetida()).isTrue();
        verify(simulador, never()).simular(any(), anyString(), any(), any(), anyInt(), any(), any(), anyBoolean());
        verify(ordenes, never()).crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(),
                any(), any(), any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any());
    }

    @Test
    void permiteCrearOrdenStopLossTrasSimulacion() {
        OrdenCreada creada = new OrdenCreada(UUID.randomUUID(), "PENDIENTE", Instant.now(), false);
        when(ordenes.crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any())).thenReturn(creada);
        var resultado = servicio.crear(USUARIO, USUARIO, "AAPL", LadoOrden.COMPRA, null,
                TipoOrden.STOP_LOSS, 1, null, new BigDecimal("190"), "clave-stop", false, false);
        assertThat(resultado.id()).isEqualTo(creada.id());
        verify(ordenes).crear(any(), any(), anyString(), any(),
                org.mockito.ArgumentMatchers.eq(TipoOrden.STOP_LOSS), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any());
    }

    @Test
    void normalizaLaClaveIdempotenteAntesDeConsultarPersistencia() {
        OrdenCreada creada = new OrdenCreada(UUID.randomUUID(), "PENDIENTE", Instant.now(), false);
        when(ordenes.crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any())).thenReturn(creada);
        servicio.crear(USUARIO, USUARIO, "AAPL", LadoOrden.COMPRA, null,
                TipoOrden.MARKET, 2, null, null, "  clave-1  ", false, false);
        verify(ordenes).buscarPorClave(org.mockito.ArgumentMatchers.eq(USUARIO),
                org.mockito.ArgumentMatchers.eq("clave-1"), anyString());
    }

    @Test
    void mercadoCerradoSeRechazaSinConfirmacionYSeEncolaConConfirmacion() {
        Instant apertura = Instant.parse("2026-12-01T14:30:00Z");
        var precioCerrado = new PrecioSimulacion("AAPL", "NASDAQ", new BigDecimal("100.00"),
                Instant.parse("2026-11-30T20:00:00Z"), false, null, null, false, apertura);
        var comision = new ComisionCalculada(new BigDecimal("200.00"), new BigDecimal("2.00"),
                new BigDecimal("4.00"), new BigDecimal("4.00"), BigDecimal.ZERO, new BigDecimal("204.00"));
        when(simulador.simular(any(), anyString(), any(), any(), anyInt(), any(), any(), anyBoolean()))
                .thenReturn(new SimulacionOrden("AAPL", LadoOrden.COMPRA, TipoOrden.MARKET, 2,
                        new BigDecimal("100.00"), comision, true, precioCerrado));
        OrdenCreada creada = new OrdenCreada(UUID.randomUUID(), "PENDIENTE", Instant.now(), false);
        when(ordenes.crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any())).thenReturn(creada);

        assertThatThrownBy(() -> servicio.crear(USUARIO, USUARIO, "AAPL", LadoOrden.COMPRA, null,
                TipoOrden.MARKET, 2, null, null, "clave-cerrado", false, false))
                .isInstanceOf(co.edu.udistrital.accionesud.ordenes.domain.exception.MercadoCerradoException.class);
        servicio.crear(USUARIO, USUARIO, "AAPL", LadoOrden.COMPRA, null,
                TipoOrden.MARKET, 2, null, null, "clave-confirmada", false, true);
        verify(ordenes).crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), org.mockito.ArgumentMatchers.eq(true),
                org.mockito.ArgumentMatchers.eq(apertura));
    }

    @Test
    void restriccionSinFechaDeFinPermiteColaSoloConConfirmacion() {
        var precioCerradoSinApertura = new PrecioSimulacion("AAPL", "NASDAQ", new BigDecimal("100.00"),
                Instant.parse("2026-11-30T20:00:00Z"), false, null, null, false, null,
                "America/New_York");
        var comision = new ComisionCalculada(new BigDecimal("100.00"), new BigDecimal("1.00"),
                new BigDecimal("2.00"), new BigDecimal("2.00"), BigDecimal.ZERO, new BigDecimal("102.00"));
        when(simulador.simular(any(), anyString(), any(), any(), anyInt(), any(), any(), anyBoolean()))
                .thenReturn(new SimulacionOrden("AAPL", LadoOrden.COMPRA, TipoOrden.MARKET, 1,
                        new BigDecimal("100.00"), comision, true, precioCerradoSinApertura));
        when(ordenes.crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), anyBoolean(), any())).thenReturn(
                new OrdenCreada(UUID.randomUUID(), "PENDIENTE", Instant.now(), false, null, "America/New_York"));

        servicio.crear(USUARIO, USUARIO, "AAPL", LadoOrden.COMPRA, null,
                TipoOrden.MARKET, 1, null, null, "clave-restriccion", false, true);

        verify(ordenes).crear(any(), any(), anyString(), any(), any(), anyInt(), any(), any(), any(), any(),
                any(), anyString(), anyString(), anyString(), any(), org.mockito.ArgumentMatchers.eq(true),
                org.mockito.ArgumentMatchers.isNull());
    }

    private static SimulacionOrden simulacion(boolean suficiente) {
        BigDecimal precio = new BigDecimal("100.00");
        var comision = new ComisionCalculada(new BigDecimal("200.00"), new BigDecimal("2.00"),
                new BigDecimal("4.00"), new BigDecimal("4.00"), BigDecimal.ZERO, new BigDecimal("204.00"));
        var mercado = new PrecioSimulacion("AAPL", "NASDAQ", precio, Instant.parse("2026-11-28T12:00:00Z"),
                false, null, null, true, null);
        return new SimulacionOrden("AAPL", LadoOrden.COMPRA, TipoOrden.MARKET, 2, precio,
                comision, suficiente, mercado);
    }
}
