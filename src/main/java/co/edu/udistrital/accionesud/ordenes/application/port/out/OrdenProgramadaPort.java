package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistencia y coordinación atómica de órdenes pendientes de apertura. */
public interface OrdenProgramadaPort {

    List<OrdenProgramada> listarPendientes();

    void reprogramar(UUID ordenId, Instant programadaPara, String traceId);

    /** Reclama atómicamente la orden si su último intento no está dentro del lease activo. */
    boolean reclamar(UUID ordenId, Instant programadaEsperada, Instant reclamarDespuesDe,
                     Instant marcaDespacho, String traceId);

    /** Completa el despacho si la marca temporal todavía pertenece a esta ejecución. */
    boolean completar(UUID ordenId, Instant marcaDespacho, Integer estadoFinalId, String traceId);

    /** Deja la orden en cola con un nuevo instante para reintentar. */
    void reintentar(UUID ordenId, Instant marcaDespacho, Instant reintentarEn, String traceId);

    record OrdenProgramada(UUID id, int estadoId, UUID cuentaId, Integer accionId, UUID actorId, String ticker,
                           String mercadoCodigo, OrdenBroker.Lado lado, int cantidad, OrdenBroker.Tipo tipo,
                           BigDecimal precioLimite, BigDecimal precioStop, BigDecimal precioReferencia,
                           Instant programadaPara, String traceId) { }
}
