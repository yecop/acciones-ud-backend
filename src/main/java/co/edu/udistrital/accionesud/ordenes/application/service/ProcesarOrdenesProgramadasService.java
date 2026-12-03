package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarEstadoMercadoUseCase;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.ProcesarOrdenesProgramadasUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort.OrdenProgramada;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Revalida horarios en cada ciclo y despacha, con lease durable e idempotente, las órdenes con
 * despacho pendiente: MARKET/LIMIT recién creadas o encoladas y condicionales ya activadas.
 */
public class ProcesarOrdenesProgramadasService implements ProcesarOrdenesProgramadasUseCase {

    private static final Logger LOG = LoggerFactory.getLogger(ProcesarOrdenesProgramadasService.class);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration REINTENTO = LEASE;

    private final OrdenProgramadaPort ordenes;
    private final ConsultarEstadoMercadoUseCase mercados;
    private final EnviarOrdenAlpacaUseCase alpaca;
    private final EjecutarOrdenInternacionalUseCase internacional;
    private final BrokerOrdenesPort brokerSimulado;
    private final TransaccionPort transaccion;
    private final Clock reloj;

    public ProcesarOrdenesProgramadasService(OrdenProgramadaPort ordenes,
                                              ConsultarEstadoMercadoUseCase mercados,
                                              EnviarOrdenAlpacaUseCase alpaca,
                                              EjecutarOrdenInternacionalUseCase internacional,
                                              TransaccionPort transaccion, Clock reloj) {
        this(ordenes, mercados, alpaca, internacional, null, transaccion, reloj);
    }

    public ProcesarOrdenesProgramadasService(OrdenProgramadaPort ordenes,
                                              ConsultarEstadoMercadoUseCase mercados,
                                              EnviarOrdenAlpacaUseCase alpaca,
                                              EjecutarOrdenInternacionalUseCase internacional,
                                              BrokerOrdenesPort brokerSimulado,
                                              TransaccionPort transaccion, Clock reloj) {
        this.ordenes = Objects.requireNonNull(ordenes);
        this.mercados = Objects.requireNonNull(mercados);
        this.alpaca = alpaca;
        this.internacional = internacional;
        this.brokerSimulado = brokerSimulado;
        this.transaccion = Objects.requireNonNull(transaccion);
        this.reloj = Objects.requireNonNull(reloj);
    }

    @Override
    public void procesar() {
        for (OrdenProgramada orden : ordenes.listarPendientes()) {
            try {
                procesar(orden);
            } catch (RuntimeException e) {
                LOG.warn("No se pudo procesar la orden programada id={}: {}", orden.id(), e.getMessage());
            }
        }
    }

    private void procesar(OrdenProgramada orden) {
        Instant ahora = reloj.instant().truncatedTo(ChronoUnit.MICROS);
        CodigoMercado codigo = CodigoMercado.desde(orden.mercadoCodigo());
        var estado = mercados.consultarEstado(codigo);
        if (!estado.abierto()) {
            transaccion.enTransaccion(() -> {
                ordenes.reprogramar(orden.id(), estado.proximaApertura().orElse(null), orden.traceId());
                return null;
            });
            return;
        }
        if (orden.programadaPara() != null && orden.programadaPara().isAfter(ahora)) {
            // Una apertura anticipada cambia el siguiente instante válido; un lease/reintento
            // de una orden ya reclamada conserva su espera y evita reenvíos prematuros.
            if (orden.estadoId() == 1) {
                transaccion.enTransaccion(() -> {
                    ordenes.reprogramar(orden.id(), ahora, orden.traceId());
                    return null;
                });
            }
            return;
        }

        // PostgreSQL TIMESTAMPTZ guarda microsegundos; usar el mismo instante normalizado
        // como token evita completar una marca distinta a la persistida.
        Instant reclamarDespuesDe = ahora.minus(LEASE);
        boolean reclamada = transaccion.enTransaccion(() -> ordenes.reclamar(
                orden.id(), orden.programadaPara(), reclamarDespuesDe, ahora, orden.traceId()));
        if (!reclamada) return;

        var estadoAntesDeEnviar = mercados.consultarEstado(codigo);
        if (!estadoAntesDeEnviar.abierto()) {
            transaccion.enTransaccion(() -> {
                ordenes.reprogramar(orden.id(), estadoAntesDeEnviar.proximaApertura().orElse(null), orden.traceId());
                return null;
            });
            return;
        }

        try {
            Integer estadoFinal = despachar(orden);
            transaccion.enTransaccion(() -> ordenes.completar(
                    orden.id(), ahora, estadoFinal, orden.traceId()));
        } catch (RuntimeException e) {
            Instant reintentarEn = reloj.instant().plus(REINTENTO);
            transaccion.enTransaccion(() -> {
                ordenes.reintentar(orden.id(), ahora, reintentarEn, orden.traceId());
                return null;
            });
            throw e;
        }
    }

    private Integer despachar(OrdenProgramada orden) {
        // Una condicional solo llega aquí activada: su condición ya se cumplió localmente, así que
        // se envía a mercado (Alpaca no tiene un tipo "take_profit").
        if (orden.tipo() == OrdenBroker.Tipo.STOP_LOSS || orden.tipo() == OrdenBroker.Tipo.TAKE_PROFIT) {
            orden = new OrdenProgramada(orden.id(), orden.estadoId(), orden.cuentaId(), orden.accionId(),
                    orden.actorId(), orden.ticker(), orden.mercadoCodigo(), orden.lado(), orden.cantidad(),
                    OrdenBroker.Tipo.MARKET, null, null, orden.precioReferencia(), orden.programadaPara(),
                    orden.traceId());
        }
        CodigoMercado mercado = CodigoMercado.desde(orden.mercadoCodigo());
        if (mercado == CodigoMercado.NYSE || mercado == CodigoMercado.NASDAQ) {
            if (alpaca != null) {
                alpaca.enviar(new OrdenLocal(orden.id(), orden.cuentaId(), orden.accionId(), orden.actorId(),
                        orden.ticker(), orden.lado(), orden.cantidad(), orden.tipo(), orden.precioLimite(),
                        orden.precioStop(), orden.traceId()));
                return null; // El flujo Alpaca persiste su estado externo e historial.
            }
            if (brokerSimulado == null) {
                throw new IllegalStateException("El envío de órdenes de EE. UU. no está configurado");
            }
            OrdenBroker.Respuesta respuesta = brokerSimulado.enviar(solicitudBroker(orden));
            return estadoInterno(respuesta.estado());
        }
        if (internacional == null) {
            throw new IllegalStateException("El envío internacional no está configurado");
        }
        var resultado = internacional.ejecutar(new SolicitudEjecucionInternacional(
                orden.id(), orden.cuentaId(), orden.ticker(), orden.lado(), orden.cantidad(), orden.tipo(),
                orden.precioLimite(), orden.precioStop(), null));
        if (resultado.estado() == OrdenBroker.Estado.EJECUTADA) return 11;
        if (resultado.estado() == OrdenBroker.Estado.PARCIALMENTE_EJECUTADA) return 4;
        if (resultado.estado() == OrdenBroker.Estado.RECHAZADA) return 6;
        if (resultado.estado() == OrdenBroker.Estado.CANCELADA) return 5;
        if (resultado.estado() == OrdenBroker.Estado.EXPIRADA) return 7;
        return null;
    }

    private static OrdenBroker.Solicitud solicitudBroker(OrdenProgramada orden) {
        return new OrdenBroker.Solicitud(orden.id().toString(), orden.ticker(), orden.lado(),
                orden.cantidad(), orden.tipo(), orden.precioLimite(), orden.precioStop());
    }

    private static Integer estadoInterno(OrdenBroker.Estado estado) {
        return switch (estado) {
            case ACEPTADA -> 2;
            case PARCIALMENTE_EJECUTADA -> 4;
            case EJECUTADA -> 11;
            case CANCELADA -> 5;
            case RECHAZADA -> 6;
            case EXPIRADA -> 7;
        };
    }
}
