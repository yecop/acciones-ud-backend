package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.domain.exception.ConflictoIdempotenciaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesRepositorioPort;
import co.edu.udistrital.accionesud.ordenes.application.dto.HistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.TransaccionOrden;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCondicionalPendiente;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Respaldo de desarrollo sin base de datos. Solo conserva la orden y la clave en memoria:
 * no reserva efectivo ni acciones y no debe utilizarse en pruebas de persistencia o rollback.
 */
public class OrdenesEnMemoriaAdapter implements OrdenesRepositorioPort {
    private record Entrada(String hash, OrdenCreada orden, String ticker, LadoOrden lado,
                           TipoOrden tipo, BigDecimal precioStop) { }
    private final Map<String, Entrada> ordenes = new HashMap<>();

    @Override
    public synchronized java.util.List<OrdenCondicionalPendiente> buscarPendientesCondicionales() {
        return ordenes.values().stream()
                .filter(e -> "PENDIENTE".equals(e.orden().estado()))
                .filter(e -> e.tipo() == TipoOrden.STOP_LOSS || e.tipo() == TipoOrden.TAKE_PROFIT)
                .map(e -> new OrdenCondicionalPendiente(e.orden().id(), e.ticker(), e.lado(), e.tipo(), e.precioStop()))
                .toList();
    }

    @Override
    public synchronized boolean activarSiPendiente(UUID ordenId, BigDecimal precioObservado, Instant observadoEn,
                                                   String traceId, String motivo) {
        for (var entrada : ordenes.entrySet()) {
            Entrada valor = entrada.getValue();
            if (valor.orden().id().equals(ordenId) && "PENDIENTE".equals(valor.orden().estado())) {
                OrdenCreada anterior = valor.orden();
                ordenes.put(entrada.getKey(), new Entrada(valor.hash(),
                        new OrdenCreada(anterior.id(), "ACTIVADA", anterior.creadaEn(), false),
                        valor.ticker(), valor.lado(), valor.tipo(), valor.precioStop()));
                return true;
            }
        }
        return false;
    }

    @Override
    public synchronized Optional<OrdenCreada> buscarPorClave(UUID inversionistaId, String clave, String hash) {
        Entrada entrada = ordenes.get(inversionistaId + ":" + clave);
        if (entrada == null) return Optional.empty();
        if (!entrada.hash().equals(hash)) throw new ConflictoIdempotenciaException();
        OrdenCreada o = entrada.orden();
        return Optional.of(new OrdenCreada(o.id(), o.estado(), o.creadaEn(), true,
                o.programadaPara(), o.zonaHoraria()));
    }

    @Override
    public synchronized OrdenCreada crear(UUID inversionistaId, UUID actorId, String ticker, LadoOrden lado,
            TipoOrden tipo, int cantidad, BigDecimal precioLimite, BigDecimal precioStop,
            BigDecimal precioReferencia, BigDecimal montoReservado, Instant precioObservadoEn,
            String clave, String hash, String traceId, UUID comisionistaId, boolean encolada,
            Instant programadaPara) {
        Optional<OrdenCreada> previa = buscarPorClave(inversionistaId, clave, hash);
        if (previa.isPresent()) return previa.get();
        OrdenCreada creada = new OrdenCreada(UUID.randomUUID(), "PENDIENTE", Instant.now(), false,
                encolada ? programadaPara : null, null);
        ordenes.put(inversionistaId + ":" + clave,
                new Entrada(hash, creada, ticker, lado, tipo, precioStop));
        return creada;
    }

    @Override
    public PaginaOrdenes<OrdenResumen> listar(UUID inversionistaId, String estado, String ticker,
                                              Instant desde, Instant hasta, int pagina, int tamano) {
        return new PaginaOrdenes<>(List.of(), pagina, tamano, 0, 0);
    }

    @Override public Optional<OrdenResumen> buscar(UUID inversionistaId, UUID ordenId) { return Optional.empty(); }
    @Override public PaginaOrdenes<HistorialOrden> historial(UUID inversionistaId, UUID ordenId, int pagina, int tamano) {
        throw new OrdenNoEncontradaException();
    }
    @Override public PaginaOrdenes<TransaccionOrden> transacciones(UUID inversionistaId, UUID ordenId,
                                                                     int pagina, int tamano) {
        throw new OrdenNoEncontradaException();
    }
    @Override public void cancelar(UUID inversionistaId, UUID ordenId, UUID actorId, String traceId) {
        throw new OrdenNoEncontradaException();
    }
}
