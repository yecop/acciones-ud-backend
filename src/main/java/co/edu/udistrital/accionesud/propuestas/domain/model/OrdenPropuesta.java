package co.edu.udistrital.accionesud.propuestas.domain.model;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Una orden dentro de la propuesta. {@code ordenId} queda con la orden real del cliente cuando el
 * comisionista firma.
 */
public record OrdenPropuesta(UUID id, int posicion, String ticker, LadoOrden lado, TipoOrden tipo, int cantidad,
                             BigDecimal precioLimite, UUID ordenId) {

    public OrdenPropuesta {
        Objects.requireNonNull(id);
        Objects.requireNonNull(ticker);
        Objects.requireNonNull(lado);
        Objects.requireNonNull(tipo);
    }

    /** Clave idempotente con la que se crea su orden al firmar: repetir la firma no la duplica. */
    public String claveIdempotencia() {
        return "propuesta-" + id;
    }
}
