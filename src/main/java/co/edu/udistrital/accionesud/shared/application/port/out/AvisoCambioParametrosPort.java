package co.edu.udistrital.accionesud.shared.application.port.out;

/**
 * Aviso de que un parámetro de negocio cambió (SCRUM-48).
 *
 * <p>Los lectores con caché (p. ej. {@code ParametrosPort} en órdenes) lo implementan o se
 * conectan a él para que el cambio confirmado por un administrador se vea de inmediato.</p>
 */
public interface AvisoCambioParametrosPort {

    void parametroActualizado(String clave);
}
