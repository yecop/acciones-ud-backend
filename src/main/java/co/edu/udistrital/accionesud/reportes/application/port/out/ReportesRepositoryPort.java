package co.edu.udistrital.accionesud.reportes.application.port.out;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lecturas del reporte; cada familia mantiene sus agregados y su detalle paginado. */
public interface ReportesRepositoryPort {
    Optional<UUID> cuentaDelInversionista(UUID inversionistaId);
    Optional<UUID> cuentaDelCliente(UUID clienteId);
    Map<String, Object> generar(UUID cuentaId, UUID comisionistaId, Instant desde, Instant hasta,
                                int pagina, int tamano);
}
