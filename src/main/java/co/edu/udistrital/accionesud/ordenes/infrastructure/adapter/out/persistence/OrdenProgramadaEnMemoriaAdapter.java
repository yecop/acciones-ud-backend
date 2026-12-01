package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenProgramadaPort;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Fallback para ejecuciones sin JDBC: el adaptador de órdenes en memoria no conserva reservas/cola. */
public class OrdenProgramadaEnMemoriaAdapter implements OrdenProgramadaPort {
    @Override public List<OrdenProgramada> listarPendientes() { return List.of(); }
    @Override public void reprogramar(UUID ordenId, Instant programadaPara, String traceId) { }
    @Override public boolean reclamar(UUID ordenId, Instant programadaEsperada, Instant reclamarDespuesDe,
                                      Instant marcaDespacho, String traceId) { return false; }
    @Override public boolean completar(UUID ordenId, Instant marcaDespacho, Integer estadoFinalId,
                                       String traceId) { return false; }
    @Override public void reintentar(UUID ordenId, Instant marcaDespacho, Instant reintentarEn,
                                     String traceId) { }
}
