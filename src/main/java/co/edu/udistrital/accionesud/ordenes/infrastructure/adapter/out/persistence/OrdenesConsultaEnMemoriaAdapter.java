package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.dto.EntradaHistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.FiltroOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesConsultaPort;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoCancelableException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Respaldo en memoria del puerto de consulta/cancelación, para entornos sin base de datos y
 * pruebas. No comparte estado con {@link OrdenesEnMemoriaAdapter}; las órdenes se precargan con
 * {@link #guardar}. Imita las reglas de negocio: solo PENDIENTE y EN_REVISION son cancelables.
 */
public class OrdenesConsultaEnMemoriaAdapter implements OrdenesConsultaPort {

    private record Registro(UUID inversionistaId, OrdenResumen resumen,
                            List<EntradaHistorialOrden> historial) { }

    private final Map<UUID, Registro> ordenes = new ConcurrentHashMap<>();

    /** Precarga una orden con su historial (uso en pruebas o seeds). */
    public synchronized void guardar(UUID inversionistaId, OrdenResumen resumen,
                                     List<EntradaHistorialOrden> historial) {
        ordenes.put(resumen.id(), new Registro(inversionistaId, resumen, new ArrayList<>(historial)));
    }

    @Override
    public synchronized PaginaOrdenes listar(UUID inversionistaId, FiltroOrdenes filtro) {
        List<OrdenResumen> todas = ordenes.values().stream()
                .filter(r -> r.inversionistaId().equals(inversionistaId))
                .map(Registro::resumen)
                .filter(o -> filtro.estado() == null || filtro.estado().isBlank()
                        || o.estado().equalsIgnoreCase(filtro.estado().trim()))
                .filter(o -> filtro.ticker() == null || filtro.ticker().isBlank()
                        || o.ticker().equalsIgnoreCase(filtro.ticker().trim()))
                .filter(o -> filtro.lado() == null || o.lado() == filtro.lado())
                .filter(o -> filtro.desde() == null || !o.creadaEn().isBefore(filtro.desde()))
                .filter(o -> filtro.hasta() == null || !o.creadaEn().isAfter(filtro.hasta()))
                .sorted((a, b) -> b.creadaEn().compareTo(a.creadaEn()))
                .toList();
        int pagina = Math.max(0, filtro.pagina());
        int tamano = filtro.tamano() <= 0 ? 20 : filtro.tamano();
        int desde = Math.min(pagina * tamano, todas.size());
        int hasta = Math.min(desde + tamano, todas.size());
        List<OrdenResumen> contenido = new ArrayList<>(todas.subList(desde, hasta));
        int totalPaginas = (int) ((todas.size() + (long) tamano - 1) / tamano);
        return new PaginaOrdenes(contenido, pagina, tamano, todas.size(), totalPaginas);
    }

    @Override
    public synchronized Optional<OrdenResumen> buscarPorId(UUID inversionistaId, UUID ordenId) {
        Registro registro = ordenes.get(ordenId);
        if (registro == null || !registro.inversionistaId().equals(inversionistaId)) return Optional.empty();
        return Optional.of(registro.resumen());
    }

    @Override
    public synchronized List<EntradaHistorialOrden> historial(UUID inversionistaId, UUID ordenId) {
        Registro registro = ordenes.get(ordenId);
        if (registro == null || !registro.inversionistaId().equals(inversionistaId)) return List.of();
        return new ArrayList<>(registro.historial());
    }

    @Override
    public synchronized OrdenResumen cancelar(UUID inversionistaId, UUID actorId, UUID ordenId, String traceId) {
        Registro registro = ordenes.get(ordenId);
        if (registro == null || !registro.inversionistaId().equals(inversionistaId)) {
            throw new OrdenNoEncontradaException(ordenId);
        }
        OrdenResumen actual = registro.resumen();
        if (!"PENDIENTE".equals(actual.estado()) && !"EN_REVISION".equals(actual.estado())) {
            throw new OrdenNoCancelableException(actual.estado());
        }
        Instant ahora = Instant.now();
        OrdenResumen cancelada = new OrdenResumen(actual.id(), actual.ticker(), actual.lado(), actual.tipo(),
                actual.cantidad(), actual.precioLimite(), actual.precioStop(), actual.precioReferencia(),
                actual.montoReservado(), "CANCELADA", actual.encolada(), actual.creadaEn(), ahora);
        List<EntradaHistorialOrden> historial = new ArrayList<>(registro.historial());
        historial.add(new EntradaHistorialOrden("CANCELADA", ahora, actorId, "Cancelada por el usuario",
                actual.precioReferencia(), null, null, traceId));
        ordenes.put(ordenId, new Registro(inversionistaId, cancelada, historial));
        return cancelada;
    }
}
