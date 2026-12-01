package co.edu.udistrital.accionesud.mercado.domain.port.out;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Puerto de salida que conserva las llamadas hechas a un proveedor dentro de una ventana
 * de cuota larga (p. ej. la cuota mensual de Marketstack), para que el conteo sobreviva a
 * los reinicios de la aplicación.
 *
 * <p>Sin este registro, el limitador arranca con el balde lleno en cada reinicio y la cuota
 * del periodo de facturación se podría gastar varias veces.</p>
 */
public interface RegistroConsumoCuotaPort {

    /**
     * Llamadas registradas para el proveedor y la ventana dados, posteriores a {@code desde}.
     * Ante un fallo del almacenamiento devuelve lo que tenga disponible (o una lista vacía).
     */
    List<Instant> llamadasDesde(String proveedor, Duration periodo, Instant desde);

    /** Registra una llamada hecha en {@code instante} dentro de la ventana {@code periodo}. */
    void registrar(String proveedor, Duration periodo, Instant instante);
}
