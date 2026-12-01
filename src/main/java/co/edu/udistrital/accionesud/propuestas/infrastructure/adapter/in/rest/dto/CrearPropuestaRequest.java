package co.edu.udistrital.accionesud.propuestas.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaOrdenPropuesta;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaPropuesta;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CrearPropuestaRequest(UUID clienteId, String titulo, String nota, UUID estrategiaId,
                                    List<OrdenPropuestaRequest> ordenes, Instant venceEn) {

    public NuevaPropuesta aSolicitud() {
        List<NuevaOrdenPropuesta> solicitadas = ordenes == null ? null
                : ordenes.stream().map(o -> o == null ? null : o.aSolicitud()).toList();
        return new NuevaPropuesta(clienteId, titulo, nota, estrategiaId, solicitadas, venceEn);
    }
}
