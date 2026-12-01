package co.edu.udistrital.accionesud.suscripciones.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Stripe no respondió o rechazó la solicitud. HTTP 502. */
public class PasarelaSuscripcionesNoDisponibleException extends DomainException {

    public PasarelaSuscripcionesNoDisponibleException(String mensaje) {
        super("PASARELA_NO_DISPONIBLE", mensaje);
    }

    public PasarelaSuscripcionesNoDisponibleException(String mensaje, Throwable causa) {
        super("PASARELA_NO_DISPONIBLE", mensaje, causa);
    }
}
