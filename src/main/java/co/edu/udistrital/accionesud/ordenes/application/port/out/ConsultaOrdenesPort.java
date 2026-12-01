package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.application.dto.HistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.TransaccionOrden;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConsultaOrdenesPort {
    PaginaOrdenes<OrdenResumen> listar(UUID inversionistaId, String estado, String ticker,
                                        Instant desde, Instant hasta, int pagina, int tamano);
    Optional<OrdenResumen> buscar(UUID inversionistaId, UUID ordenId);
    PaginaOrdenes<HistorialOrden> historial(UUID inversionistaId, UUID ordenId, int pagina, int tamano);
    PaginaOrdenes<TransaccionOrden> transacciones(UUID inversionistaId, UUID ordenId, int pagina, int tamano);
    void cancelar(UUID inversionistaId, UUID ordenId, UUID actorId, String traceId);
}
