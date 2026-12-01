package co.edu.udistrital.accionesud.suscripciones.application.port.in;

import co.edu.udistrital.accionesud.suscripciones.application.dto.CheckoutSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Plan;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Planes, suscripción actual, pago y cancelación (SCRUM-54). */
public interface GestionarSuscripcionUseCase {

    List<Plan> planes();

    /** La suscripción más reciente del inversionista; vacío si nunca tuvo una (plan básico). */
    Optional<Suscripcion> actual(UUID inversionistaId);

    /**
     * Crea (o retoma) la suscripción PENDIENTE y su sesión de Stripe Checkout. La suscripción solo
     * se activa cuando llega el aviso firmado de Stripe.
     */
    CheckoutSuscripcion iniciarPago(UUID inversionistaId, String codigoPlan);

    /** Cancela la suscripción vigente, también en Stripe; vacío si nunca tuvo una. */
    Optional<Suscripcion> cancelar(UUID inversionistaId);
}
