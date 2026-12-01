package co.edu.udistrital.accionesud.seguimiento.application.port.out;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/** Catálogo de acciones y cotización en caché (lo implementa el módulo de mercado). */
public interface CatalogoPreciosPort {

    Optional<AccionCatalogo> accion(String ticker);

    /** Vacío si no hay cotización o el proveedor no responde. */
    Optional<PrecioActual> precio(String ticker);

    record AccionCatalogo(String ticker, String nombre, String moneda) {
        public AccionCatalogo {
            Objects.requireNonNull(ticker);
            Objects.requireNonNull(moneda);
        }
    }

    /** @param desactualizado el dato superó su antigüedad máxima: no se usa para disparar alertas. */
    record PrecioActual(BigDecimal precio, boolean desactualizado) {
        public PrecioActual {
            Objects.requireNonNull(precio);
        }
    }
}
