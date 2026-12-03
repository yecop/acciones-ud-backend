package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarEstadoMercadoUseCase;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.EstadoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.EstadoMercadoSnapshot;
import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort.OrdenProgramada;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProcesarOrdenesProgramadasServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T15:00:00Z");
    private static final Instant PROGRAMADA = Instant.parse("2026-12-01T14:30:00Z");
    private static final Instant RECLAMAR_DESPUES = AHORA.minusSeconds(120);
    private static final UUID ORDEN_ID = UUID.fromString("670703ea-50b3-481f-b006-3bbbd4123642");
    private final OrdenProgramadaPort ordenes = mock(OrdenProgramadaPort.class);
    private final ConsultarEstadoMercadoUseCase mercados = mock(ConsultarEstadoMercadoUseCase.class);
    private final EnviarOrdenAlpacaUseCase alpaca = mock(EnviarOrdenAlpacaUseCase.class);
    private final EjecutarOrdenInternacionalUseCase internacional = mock(EjecutarOrdenInternacionalUseCase.class);
    private final TransaccionPort transaccion = new TransaccionPort() {
        @Override public <T> T enTransaccion(java.util.function.Supplier<T> trabajo) { return trabajo.get(); }
    };
    private final Clock reloj = Clock.fixed(AHORA, ZoneId.of("UTC"));
    private final ProcesarOrdenesProgramadasService servicio = new ProcesarOrdenesProgramadasService(
            ordenes, mercados, alpaca, internacional, transaccion, reloj);

    @BeforeEach
    void preparar() {
        when(ordenes.listarPendientes()).thenReturn(List.of(orden(CodigoMercado.NASDAQ, PROGRAMADA)));
        when(mercados.consultarEstado(CodigoMercado.NASDAQ)).thenReturn(estado(CodigoMercado.NASDAQ, true, null));
        when(ordenes.reclamar(eq(ORDEN_ID), eq(PROGRAMADA), eq(RECLAMAR_DESPUES), eq(AHORA), anyString()))
                .thenReturn(true, false);
    }

    @Test
    void mercadoCerradoReprogramaConLaSiguienteAperturaCalculada() {
        Instant siguienteApertura = Instant.parse("2026-12-07T14:30:00Z");
        when(mercados.consultarEstado(CodigoMercado.NASDAQ)).thenReturn(estado(CodigoMercado.NASDAQ, false, siguienteApertura));

        servicio.procesar();

        verify(ordenes).reprogramar(ORDEN_ID, siguienteApertura, "trace-41");
        verify(ordenes, never()).reclamar(any(), any(), any(), any(), anyString());
        verifyNoInteractions(alpaca, internacional);
    }

    @Test
    void aperturaReclamaDespachaUnaVezYCompletaLaCola() {
        servicio.procesar();
        servicio.procesar();

        verify(ordenes, times(2)).reclamar(eq(ORDEN_ID), eq(PROGRAMADA), eq(RECLAMAR_DESPUES),
                eq(AHORA), anyString());
        verify(alpaca, times(1)).enviar(any());
        verify(ordenes, times(1)).completar(eq(ORDEN_ID), eq(AHORA), isNull(), eq("trace-41"));
    }

    @Test
    void noDespachaSiOtraInstanciaYaReclamoLaOrden() {
        when(ordenes.reclamar(eq(ORDEN_ID), eq(PROGRAMADA), eq(RECLAMAR_DESPUES), eq(AHORA), anyString()))
                .thenReturn(false);

        servicio.procesar();

        verifyNoInteractions(alpaca, internacional);
        verify(ordenes, never()).completar(any(), any(), any(), anyString());
    }

    @Test
    void siElMercadoCierraDespuesDelReclamoReprogramaSinEnviar() {
        Instant siguienteApertura = AHORA.plusSeconds(86_400);
        when(mercados.consultarEstado(CodigoMercado.NASDAQ))
                .thenReturn(estado(CodigoMercado.NASDAQ, true, null),
                        estado(CodigoMercado.NASDAQ, false, siguienteApertura));

        servicio.procesar();

        verify(ordenes).reprogramar(ORDEN_ID, siguienteApertura, "trace-41");
        verifyNoInteractions(alpaca, internacional);
        verify(ordenes, never()).completar(any(), any(), any(), anyString());
    }

    @Test
    void respetaElTiempoDeEsperaDeUnaOrdenYaReclamada() {
        OrdenProgramada conLease = new OrdenProgramada(ORDEN_ID, 2, UUID.randomUUID(), 1,
                UUID.randomUUID(), "AAPL", "NASDAQ", OrdenBroker.Lado.COMPRA, 2,
                OrdenBroker.Tipo.MARKET, null, null, new BigDecimal("200.00"), AHORA.plusSeconds(120), "trace-41");
        when(ordenes.listarPendientes()).thenReturn(List.of(conLease));

        servicio.procesar();

        verify(ordenes, never()).reclamar(any(), any(), any(), any(), anyString());
        verifyNoInteractions(alpaca, internacional);
    }

    @Test
    void unaFallaDeProveedorDejaLaOrdenEnColaParaReintento() {
        doThrow(new IllegalStateException("proveedor no disponible")).when(alpaca).enviar(any());

        servicio.procesar();

        verify(ordenes).reintentar(eq(ORDEN_ID), eq(AHORA), eq(AHORA.plusSeconds(120)), eq("trace-41"));
    }

    @Test
    void ejecucionInternacionalQuedaEnEstadoEjecutada() {
        OrdenProgramada internacionalProgramada = orden(CodigoMercado.LSE, PROGRAMADA);
        when(ordenes.listarPendientes()).thenReturn(List.of(internacionalProgramada));
        when(mercados.consultarEstado(CodigoMercado.LSE)).thenReturn(estado(CodigoMercado.LSE, true, null));
        when(ordenes.reclamar(eq(ORDEN_ID), eq(PROGRAMADA), eq(RECLAMAR_DESPUES), eq(AHORA), anyString()))
                .thenReturn(true);
        when(internacional.ejecutar(any())).thenReturn(new ResultadoEjecucionInternacional(
                ORDEN_ID, "broker-1", "fill-1", "LSE", OrdenBroker.Estado.EJECUTADA, 2,
                new BigDecimal("100.00"), AHORA, "trace-41", null, true));

        servicio.procesar();

        verify(internacional).ejecutar(any());
        verify(ordenes).completar(ORDEN_ID, AHORA, 11, "trace-41");
    }

    @Test
    void unaOrdenCreadaConElMercadoAbiertoSeEnviaEnElSiguienteCiclo() {
        // Sin programada_para: se creó con el mercado abierto y no debe esperar a ninguna apertura.
        when(ordenes.listarPendientes()).thenReturn(List.of(orden(CodigoMercado.NASDAQ, null)));
        when(ordenes.reclamar(eq(ORDEN_ID), isNull(), eq(RECLAMAR_DESPUES), eq(AHORA), anyString()))
                .thenReturn(true);

        servicio.procesar();

        verify(alpaca).enviar(any());
        verify(ordenes).completar(eq(ORDEN_ID), eq(AHORA), isNull(), eq("trace-41"));
    }

    @Test
    void unaCondicionalActivadaSeEnviaAMercadoSinPrecios() {
        OrdenProgramada activada = new OrdenProgramada(ORDEN_ID, 12, UUID.randomUUID(), 1,
                UUID.randomUUID(), "AAPL", "NASDAQ", OrdenBroker.Lado.VENTA, 2,
                OrdenBroker.Tipo.TAKE_PROFIT, null, new BigDecimal("250.00"), new BigDecimal("251.00"),
                null, "trace-41");
        when(ordenes.listarPendientes()).thenReturn(List.of(activada));
        when(ordenes.reclamar(eq(ORDEN_ID), isNull(), eq(RECLAMAR_DESPUES), eq(AHORA), anyString()))
                .thenReturn(true);

        servicio.procesar();

        ArgumentCaptor<OrdenAlpacaRepositoryPort.OrdenLocal> enviada =
                ArgumentCaptor.forClass(OrdenAlpacaRepositoryPort.OrdenLocal.class);
        verify(alpaca).enviar(enviada.capture());
        assertThat(enviada.getValue().tipo()).isEqualTo(OrdenBroker.Tipo.MARKET);
        assertThat(enviada.getValue().precioLimite()).isNull();
        assertThat(enviada.getValue().precioStop()).isNull();
    }

    private static OrdenProgramada orden(CodigoMercado mercado, Instant programada) {
        return new OrdenProgramada(ORDEN_ID, 1, UUID.randomUUID(), 1, UUID.randomUUID(), "AAPL",
                mercado.name(), OrdenBroker.Lado.COMPRA, 2, OrdenBroker.Tipo.MARKET, null,
                null, new BigDecimal("200.00"), programada, "trace-41");
    }

    private static EstadoMercadoSnapshot estado(CodigoMercado codigo, boolean abierto, Instant proximaApertura) {
        return new EstadoMercadoSnapshot(codigo,
                abierto ? EstadoMercado.ABIERTO : EstadoMercado.CERRADO,
                ZonedDateTime.ofInstant(AHORA, ZoneId.of("America/New_York")),
                proximaApertura, abierto ? AHORA.plusSeconds(3600) : null, List.of());
    }
}
