package co.edu.udistrital.accionesud.suscripciones.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

/** Falta accionesud.integraciones.pagos=stripe. HTTP 503. */
public class PasarelaSuscripcionesNoConfiguradaException extends DomainException {

    public PasarelaSuscripcionesNoConfiguradaException() {
        super("PASARELA_NO_CONFIGURADA", "La suscripción con pasarela de pagos no está habilitada");
    }
}
