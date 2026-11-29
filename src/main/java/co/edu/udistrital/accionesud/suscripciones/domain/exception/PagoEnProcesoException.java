package co.edu.udistrital.accionesud.suscripciones.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** La sesión de pago se completó pero el aviso de Stripe todavía no llega. HTTP 409. */
public class PagoEnProcesoException extends ConflictoException {

    public PagoEnProcesoException() {
        super("PAGO_EN_PROCESO", "El pago ya se completó y se está confirmando; intenta de nuevo en unos segundos");
    }
}
