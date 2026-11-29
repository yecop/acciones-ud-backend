package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.webhook;

import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.webhook.StripeFirmaVerificador;

import java.util.Objects;

/**
 * Verificador de firma del endpoint de suscripciones. Va envuelto para no registrar un segundo bean
 * de {@link StripeFirmaVerificador}, que dejaría ambiguo al webhook de recargas.
 */
public record FirmaWebhookSuscripciones(StripeFirmaVerificador verificador) {

    public FirmaWebhookSuscripciones {
        Objects.requireNonNull(verificador);
    }
}
