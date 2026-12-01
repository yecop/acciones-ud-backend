package co.edu.udistrital.accionesud.reportes.application.port.in;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public interface ConsultarReportesUseCase {
    Map<String, Object> deInversionista(UUID inversionistaId, Instant desde, Instant hasta,
                                        int pagina, int tamano);

    Map<String, Object> deComisionista(UUID comisionistaId, UUID clienteId, Instant desde, Instant hasta,
                                       int pagina, int tamano);
}
