package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.domain.exception.ConflictoIdempotenciaException;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Respaldo de desarrollo sin base de datos. Solo conserva la orden y la clave en memoria:
 * no reserva efectivo ni acciones y no debe utilizarse en pruebas de persistencia o rollback.
 */
public class OrdenesEnMemoriaAdapter implements OrdenesPort {
    private record Entrada(String hash, OrdenCreada orden) { }
    private final Map<String, Entrada> ordenes = new HashMap<>();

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
        ordenes.put(inversionistaId + ":" + clave, new Entrada(hash, creada));
        return creada;
    }
}
