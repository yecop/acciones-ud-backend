package co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.propuestas.application.dto.DetallePropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.EventoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.OrdenPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.Propuesta;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Propuesta tal como la consume el front; {@code historial} solo viene en el detalle. */
public record PropuestaResponse(UUID id, String titulo, String nota, String estado, UUID clienteId,
                                String clienteNombre, UUID comisionistaId, String comisionistaNombre,
                                EstrategiaRef estrategia, List<OrdenResponse> ordenes, String motivoRechazo,
                                List<UUID> ordenesIds, Instant creadaEn, Instant venceEn, Instant actualizadaEn,
                                @JsonInclude(JsonInclude.Include.NON_NULL) List<HistorialResponse> historial) {

    public record EstrategiaRef(UUID id, String nombre) { }

    public record OrdenResponse(String ticker, String lado, String tipo, int cantidad, BigDecimal precioLimite,
                                BigDecimal precioStop, UUID ordenId) {

        static OrdenResponse desde(OrdenPropuesta o) {
            return new OrdenResponse(o.ticker(), o.lado().name(), o.tipo().name(), o.cantidad(), o.precioLimite(),
                    null, o.ordenId());
        }
    }

    public record Actor(String tipo, UUID id) { }

    public record HistorialResponse(String estado, Instant fecha, Actor actor, String motivo) {

        static HistorialResponse desde(EventoPropuesta e) {
            return new HistorialResponse(e.estado().name(), e.fecha(), new Actor(e.actorTipo().name(), e.actorId()),
                    e.motivo());
        }
    }

    public static PropuestaResponse resumen(Propuesta p) {
        return desde(p, null);
    }

    public static PropuestaResponse detalle(DetallePropuesta d) {
        return desde(d.propuesta(), d.historial().stream().map(HistorialResponse::desde).toList());
    }

    private static PropuestaResponse desde(Propuesta p, List<HistorialResponse> historial) {
        EstrategiaRef estrategia = p.estrategiaId() == null ? null
                : new EstrategiaRef(p.estrategiaId(), p.estrategiaNombre());
        return new PropuestaResponse(p.id(), p.titulo(), p.nota(), p.estado().name(), p.clienteId(),
                p.clienteNombre(), p.comisionistaId(), p.comisionistaNombre(), estrategia,
                p.ordenes().stream().map(OrdenResponse::desde).toList(), p.motivoRechazo(), p.ordenesCreadas(),
                p.creadaEn(), p.venceEn(), p.actualizadaEn(), historial);
    }
}
