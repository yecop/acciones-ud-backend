package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EvaluarOrdenesCondicionalesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesCondicionalesPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.domain.service.ReglasOrdenCondicional;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Evalúa órdenes activas con la caché de cotizaciones y registra cada activación una sola vez. */
public class EvaluarOrdenesCondicionalesService implements EvaluarOrdenesCondicionalesUseCase {
    private static final Logger log = LoggerFactory.getLogger(EvaluarOrdenesCondicionalesService.class);
    private final OrdenesCondicionalesPort ordenes;
    private final PrecioSimulacionPort precios;
    private final TransaccionPort transaccion;
    private final TrazabilidadPort trazabilidad;
    private final Clock reloj;

    public EvaluarOrdenesCondicionalesService(OrdenesCondicionalesPort ordenes,
                                              PrecioSimulacionPort precios,
                                              TransaccionPort transaccion,
                                              TrazabilidadPort trazabilidad,
                                              Clock reloj) {
        this.ordenes = Objects.requireNonNull(ordenes);
        this.precios = Objects.requireNonNull(precios);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
        this.reloj = Objects.requireNonNull(reloj);
    }

    @Override
    public int evaluar() {
        int activadas = 0;
        for (var orden : ordenes.buscarPendientesCondicionales()) {
            try {
                var precio = precios.obtener(orden.ticker(), true);
                if (!precio.mercadoAbierto() || precio.desactualizada() || precio.precio() == null
                        || precio.actualizadoEn() == null || precio.actualizadoEn().isAfter(reloj.instant())
                        || !ReglasOrdenCondicional.cumplida(orden.tipo(), orden.lado(),
                                precio.precio(), orden.precioStop())) {
                    continue;
                }
                String traceId = trazabilidad.traceIdActual();
                String motivo = "Condición " + orden.tipo() + " cumplida; precio observado="
                        + precio.precio().toPlainString();
                boolean activada = transaccion.enTransaccion(() -> ordenes.activarSiPendiente(
                        orden.id(), precio.precio(), precio.actualizadoEn(), traceId, motivo));
                if (activada) {
                    activadas++;
                    log.info("Orden condicional activada: ordenId={}, tipo={}, ticker={}, traceId={}",
                            orden.id(), orden.tipo(), orden.ticker(), traceId);
                }
            } catch (RuntimeException e) {
                log.warn("No se pudo evaluar la orden condicional ordenId={}, ticker={}: {}",
                        orden.id(), orden.ticker(), e.getMessage());
            }
        }
        return activadas;
    }
}
