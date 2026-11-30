package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker;

import co.edu.udistrital.accionesud.mercado.domain.exception.ProveedorNoDisponibleException;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Broker simulado para LSE, TSE y ASX (SCRUM-44). Implementa el mismo {@link BrokerOrdenesPort}
 * que el broker simulado general y que el broker externo, sin llamadas HTTP ni credenciales.
 *
 * <ul>
 *   <li>Resuelve el mercado desde {@link PrecioSimulacionPort}; nunca lo adivina por el ticker.</li>
 *   <li>Idempotente por {@code idCliente}: un reenvío devuelve la misma orden y el mismo fill.</li>
 *   <li>Expone el fill por {@link ProveedorEjecucionesSimuladasPort} sin cambiar el DTO compartido.</li>
 * </ul>
 */
public class BrokerOrdenesInternacionalSimuladoAdapter
        implements BrokerOrdenesPort, ProveedorEjecucionesSimuladasPort {

    private static final Set<CodigoMercado> MERCADOS =
            EnumSet.of(CodigoMercado.LSE, CodigoMercado.TSE, CodigoMercado.ASX);
    private static final int ESCALA_PRECIO = 4;

    private final Map<String, EstadoOrden> ordenes = new ConcurrentHashMap<>();
    private final PrecioSimulacionPort precios;
    private final Clock reloj;
    private final TrazabilidadPort trazabilidad;
    private final AtomicBoolean caido = new AtomicBoolean(false);
    private final AtomicInteger envios = new AtomicInteger();

    public BrokerOrdenesInternacionalSimuladoAdapter(PrecioSimulacionPort precios, Clock reloj,
                                                     TrazabilidadPort trazabilidad) {
        this.precios = Objects.requireNonNull(precios);
        this.reloj = Objects.requireNonNull(reloj);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
    }

    @Override
    public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
        verificarDisponible();
        EstadoOrden estado = ordenes.compute(solicitud.idCliente(), (idCliente, actual) -> {
            if (actual != null) {
                return actual;
            }
            UUID ordenId = idClienteValido(idCliente);
            PrecioSimulacion cotizacion = cotizacion(solicitud);
            CodigoMercado mercado = mercadoSoportado(cotizacion.mercadoCodigo());
            BigDecimal precio = precioDe(solicitud, cotizacion);
            Instant ejecutadaEn = reloj.instant();
            String idExterno = "ord-int-sim-" + mercado + "-" + idCliente;
            String idEjecucion = "int-sim-" + mercado + "-" + idCliente + "-1";
            EjecucionSimulada ejecucion = new EjecucionSimulada(ordenId, idEjecucion, mercado.name(),
                    solicitud.cantidad(), precio, ejecutadaEn, trazabilidad.traceIdActual(),
                    cotizacion.mercadoAbierto());
            envios.incrementAndGet();
            return new EstadoOrden(new OrdenBroker.Respuesta(idExterno, idCliente,
                    OrdenBroker.Estado.EJECUTADA, solicitud.cantidad(), precio, null), ejecucion);
        });
        return estado.respuesta();
    }

    @Override
    public Optional<OrdenBroker.Respuesta> consultar(String idCliente) {
        verificarDisponible();
        return Optional.ofNullable(ordenes.get(idCliente)).map(EstadoOrden::respuesta);
    }

    @Override
    public OrdenBroker.Respuesta cancelar(String idCliente) {
        verificarDisponible();
        EstadoOrden actual = ordenes.get(idCliente);
        if (actual == null) {
            throw new IllegalArgumentException("El broker no conoce la orden " + idCliente);
        }
        if (actual.respuesta().estado().esFinal()) {
            return actual.respuesta();
        }
        OrdenBroker.Respuesta cancelada = new OrdenBroker.Respuesta(actual.respuesta().idExterno(),
                idCliente, OrdenBroker.Estado.CANCELADA, actual.respuesta().cantidadEjecutada(),
                actual.respuesta().precioPromedio(), null);
        ordenes.put(idCliente, new EstadoOrden(cancelada, actual.ejecucion()));
        return cancelada;
    }

    @Override
    public Optional<EjecucionSimulada> obtener(String idCliente) {
        return Optional.ofNullable(ordenes.get(idCliente)).map(EstadoOrden::ejecucion);
    }

    // ------------------------------------------------------------------ controles de prueba

    /** Hace que todas las llamadas lancen {@link BrokerOrdenesNoDisponibleException}. */
    public void simularCaida(boolean caido) {
        this.caido.set(caido);
    }

    /** Fija el estado de una orden ya enviada; los estados finales no se degradan. */
    public void fijarEstado(String idCliente, OrdenBroker.Estado estado, int cantidadEjecutada,
                            BigDecimal precioPromedio) {
        EstadoOrden actual = ordenes.get(idCliente);
        if (actual == null) {
            throw new IllegalArgumentException("El broker no conoce la orden " + idCliente);
        }
        if (actual.respuesta().estado().esFinal()) {
            return;
        }
        ordenes.put(idCliente, new EstadoOrden(new OrdenBroker.Respuesta(actual.respuesta().idExterno(),
                idCliente, estado, cantidadEjecutada, precioPromedio, null), actual.ejecucion()));
    }

    /** Altas nuevas (los reenvíos idempotentes no cuentan). */
    public int envios() {
        return envios.get();
    }

    /** Órdenes distintas registradas en el broker. */
    public int ordenesRegistradas() {
        return ordenes.size();
    }

    private void verificarDisponible() {
        if (caido.get()) {
            throw new BrokerOrdenesNoDisponibleException("Broker internacional simulado: no disponible");
        }
    }

    private static UUID idClienteValido(String idCliente) {
        try {
            return UUID.fromString(idCliente);
        } catch (IllegalArgumentException ex) {
            throw new ValidacionException("idCliente", "debe ser el UUID de una orden existente");
        }
    }

    private static CodigoMercado mercadoSoportado(String mercadoCodigo) {
        CodigoMercado mercado;
        try {
            mercado = CodigoMercado.desde(mercadoCodigo);
        } catch (IllegalArgumentException ex) {
            throw new ValidacionException("mercado", "no es un mercado conocido");
        }
        if (!MERCADOS.contains(mercado)) {
            throw new ValidacionException("mercado", "SCRUM-44 solo simula LSE, TSE y ASX");
        }
        return mercado;
    }

    private PrecioSimulacion cotizacion(OrdenBroker.Solicitud solicitud) {
        try {
            return precios.obtener(solicitud.ticker(), solicitud.tipo() == OrdenBroker.Tipo.MARKET);
        } catch (ProveedorNoDisponibleException ex) {
            // El adaptador de precio no sirve cotizaciones inventadas: se traduce al error del broker.
            throw new BrokerOrdenesNoDisponibleException(
                    "No hay cotización en caché para la orden internacional " + solicitud.ticker(), ex);
        }
    }

    private static BigDecimal precioDe(OrdenBroker.Solicitud solicitud, PrecioSimulacion cotizacion) {
        BigDecimal precio = switch (solicitud.tipo()) {
            case MARKET -> {
                if (cotizacion.precio() == null || cotizacion.precio().signum() <= 0) {
                    throw new BrokerOrdenesNoDisponibleException(
                            "No hay cotización en caché para la orden internacional " + solicitud.ticker());
                }
                yield cotizacion.precio();
            }
            case LIMIT -> solicitud.precioLimite();
            case STOP_LOSS, TAKE_PROFIT -> solicitud.precioStop();
        };
        if (precio == null || precio.signum() <= 0) {
            throw new ValidacionException("precio", "el precio de ejecución debe ser mayor que cero");
        }
        return precio.setScale(ESCALA_PRECIO, RoundingMode.HALF_UP);
    }

    private record EstadoOrden(OrdenBroker.Respuesta respuesta, EjecucionSimulada ejecucion) {
    }
}
