package co.edu.udistrital.accionesud.suscripciones.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pasarela para cobrar suscripciones (Stripe Checkout en modo {@code subscription}). Solo crea la
 * página de pago y cancela; la activación llega siempre por el webhook firmado.
 */
public interface PasarelaSuscripcionesPort {

    boolean configurada();

    /**
     * Repetirla con el mismo {@code suscripcionId} no crea otra sesión (clave de idempotencia).
     *
     * @throws co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException
     *         si el proveedor no responde o rechaza la solicitud.
     */
    SesionCheckout crearSesion(SolicitudCheckout solicitud);

    Optional<SesionCheckout> consultarSesion(String sesionId);

    /** Cierra una sesión abierta para que ya no se pueda pagar; los errores solo se registran. */
    void expirarSesion(String sesionId);

    /**
     * Cancela de inmediato la suscripción en el proveedor.
     *
     * @throws co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException
     *         si el proveedor no responde o rechaza la solicitud.
     */
    void cancelarSuscripcion(String proveedorSuscripcionId);

    record SolicitudCheckout(UUID suscripcionId, UUID inversionistaId, String nombrePlan, String intervalo,
                             BigDecimal precio, String moneda) {
        public SolicitudCheckout {
            Objects.requireNonNull(suscripcionId);
            Objects.requireNonNull(inversionistaId);
            Objects.requireNonNull(nombrePlan);
            Objects.requireNonNull(intervalo);
            Objects.requireNonNull(precio);
            Objects.requireNonNull(moneda);
        }
    }

    enum EstadoSesion { ABIERTA, COMPLETADA, VENCIDA }

    record SesionCheckout(String id, String url, Instant expiraEn, EstadoSesion estado) {
        public SesionCheckout {
            Objects.requireNonNull(id);
            Objects.requireNonNull(estado);
        }
    }
}
