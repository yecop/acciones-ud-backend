package co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.out.persistencia;

import co.edu.udistrital.accionesud.auditoria.application.dto.FiltroEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.dto.PaginaEventosAuditoria;
import co.edu.udistrital.accionesud.auditoria.application.port.out.EventoAuditoriaRepositoryPort;
import co.edu.udistrital.accionesud.auditoria.domain.model.EventoAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Consulta de la auditoría en memoria para el perfil {@code test}. Reutiliza los registros del
 * {@link AuditoriaEnMemoriaAdapter} compartido, así que ve exactamente lo que quedó confirmado.
 *
 * <p>El id se deriva del orden de inserción, suficiente para el contrato REST de pruebas.</p>
 */
public class EventoAuditoriaEnMemoriaAdapter implements EventoAuditoriaRepositoryPort {

    private static final Comparator<EventoAuditoria> RECIENTES_PRIMERO = Comparator
            .comparing(EventoAuditoria::fecha).thenComparing(EventoAuditoria::id).reversed();

    private final AuditoriaEnMemoriaAdapter auditoria;

    public EventoAuditoriaEnMemoriaAdapter(AuditoriaEnMemoriaAdapter auditoria) {
        this.auditoria = Objects.requireNonNull(auditoria);
    }

    @Override
    public PaginaEventosAuditoria listar(FiltroEventosAuditoria filtro) {
        List<RegistroAuditoria> registros = auditoria.registros();
        List<EventoAuditoria> coincidentes = new ArrayList<>();
        for (int i = 0; i < registros.size(); i++) {
            RegistroAuditoria registro = registros.get(i);
            if (filtro.tipo() != null && !filtro.tipo().equals(registro.accion())) {
                continue;
            }
            if (filtro.referenciaId() != null && !filtro.referenciaId().equals(registro.entidadId())) {
                continue;
            }
            if (filtro.desde() != null && registro.ocurridoEn().isBefore(filtro.desde())) {
                continue;
            }
            if (filtro.hastaExclusivo() != null && !registro.ocurridoEn().isBefore(filtro.hastaExclusivo())) {
                continue;
            }
            coincidentes.add(new EventoAuditoria(i + 1L, registro.accion(), registro.actorId(),
                    registro.entidadId(), registro.ocurridoEn(), registro.traceId()));
        }
        coincidentes.sort(RECIENTES_PRIMERO);
        List<EventoAuditoria> pagina = coincidentes.stream()
                .skip(filtro.desplazamiento())
                .limit(filtro.tamano())
                .toList();
        return new PaginaEventosAuditoria(pagina, filtro.pagina(), filtro.tamano(), coincidentes.size());
    }
}
