package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.out.pagos;

import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoConfiguradaException;

import java.util.Optional;

/** Sin {@code accionesud.integraciones.pagos=stripe}: pagar responde 503 {@code PASARELA_NO_CONFIGURADA}. */
public class PasarelaSuscripcionesDeshabilitadaAdapter implements PasarelaSuscripcionesPort {

    @Override
    public boolean configurada() {
        return false;
    }

    @Override
    public SesionCheckout crearSesion(SolicitudCheckout solicitud) {
        throw new PasarelaSuscripcionesNoConfiguradaException();
    }

    @Override
    public Optional<SesionCheckout> consultarSesion(String sesionId) {
        return Optional.empty();
    }

    @Override
    public void expirarSesion(String sesionId) {
        // Nada que cerrar sin pasarela.
    }

    @Override
    public void cancelarSuscripcion(String proveedorSuscripcionId) {
        throw new PasarelaSuscripcionesNoConfiguradaException();
    }
}
