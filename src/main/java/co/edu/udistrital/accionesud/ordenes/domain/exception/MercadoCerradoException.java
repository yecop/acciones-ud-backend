package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;
import java.time.Instant;

/** El mercado está cerrado y el usuario aún no confirmó encolar la orden. */
public class MercadoCerradoException extends ConflictoException {
    private final Instant proximaApertura;

    public MercadoCerradoException(Instant proximaApertura) {
        super("MERCADO_CERRADO", "El mercado está cerrado; confirma si deseas encolar la orden");
        this.proximaApertura = proximaApertura;
    }

    public Instant getProximaApertura() { return proximaApertura; }
}
