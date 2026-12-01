package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCondicionalPendiente;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistencia para evaluar y activar órdenes condicionales de forma atómica. */
public interface OrdenesCondicionalesPort {
    List<OrdenCondicionalPendiente> buscarPendientesCondicionales();

    /** Cambia PENDIENTE a ACTIVADA e inserta historial solo si todavía estaba pendiente. */
    boolean activarSiPendiente(UUID ordenId, BigDecimal precioObservado, Instant observadoEn,
                               String traceId, String motivo);
}
