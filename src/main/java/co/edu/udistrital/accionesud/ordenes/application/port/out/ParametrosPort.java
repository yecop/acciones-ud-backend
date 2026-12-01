package co.edu.udistrital.accionesud.ordenes.application.port.out;

import java.math.BigDecimal;
import java.util.Optional;

/** Lectura de parámetros decimales de negocio; la infraestructura gestiona la caché. */
public interface ParametrosPort {

    Optional<BigDecimal> obtenerDecimal(String clave);

    /** Descarta la caché para que el próximo acceso lea el valor vigente (SCRUM-48). */
    default void invalidar() {
        // Sin caché no hay nada que invalidar.
    }
}
