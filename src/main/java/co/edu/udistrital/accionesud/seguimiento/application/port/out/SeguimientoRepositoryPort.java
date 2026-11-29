package co.edu.udistrital.accionesud.seguimiento.application.port.out;

import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;
import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Watchlist y alertas sobre {@code lista_observacion_item} y {@code alerta_precio} (V14, V20). */
public interface SeguimientoRepositoryPort {

    List<ElementoWatchlist> watchlist(UUID inversionistaId);

    Optional<ElementoWatchlist> elemento(UUID inversionistaId, String ticker);

    void agregar(UUID inversionistaId, String ticker, Instant ahora);

    void cambiarElemento(UUID inversionistaId, String ticker, boolean activa);

    List<AlertaPrecio> alertas(UUID inversionistaId);

    /** Solo la alerta de ese inversionista. */
    Optional<AlertaPrecio> alerta(UUID inversionistaId, UUID alertaId);

    Optional<AlertaPrecio> alertaConRegla(UUID inversionistaId, String ticker, CondicionAlerta condicion,
                                          BigDecimal umbral);

    void guardarAlerta(AlertaPrecio alerta);

    void cambiarAlerta(UUID alertaId, boolean activa);

    /** Todas las alertas activas de condiciones soportadas. */
    List<AlertaPrecio> alertasActivas();

    /**
     * La desactiva y guarda la hora de disparo solo si sigue activa. {@code false} si otra pasada
     * (u otra instancia) ya la disparó: así cada alerta avisa una sola vez.
     */
    boolean marcarDisparada(UUID alertaId, Instant cuando);
}
