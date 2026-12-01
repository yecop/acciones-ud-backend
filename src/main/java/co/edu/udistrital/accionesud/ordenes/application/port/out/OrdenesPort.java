package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.Optional;

public interface OrdenesPort extends OrdenesCondicionalesPort {
    Optional<OrdenCreada> buscarPorClave(UUID inversionistaId, String claveIdempotencia, String hashSolicitud);

    OrdenCreada crear(UUID inversionistaId, UUID actorId, String ticker, LadoOrden lado,
                      TipoOrden tipo, int cantidad, BigDecimal precioLimite,
                      BigDecimal precioStop, BigDecimal precioReferencia, BigDecimal montoReservado,
                      Instant precioObservadoEn, String claveIdempotencia, String hashSolicitud,
                      String traceId, UUID comisionistaId, boolean encolada, Instant programadaPara);
}
