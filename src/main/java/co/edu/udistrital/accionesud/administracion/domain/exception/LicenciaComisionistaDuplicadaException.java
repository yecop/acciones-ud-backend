package co.edu.udistrital.accionesud.administracion.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.ConflictoException;

/** Dos comisionistas no pueden compartir el número de licencia. HTTP 409. */
public class LicenciaComisionistaDuplicadaException extends ConflictoException {

    public static final String CODIGO = "LICENCIA_COMISIONISTA_DUPLICADA";

    public LicenciaComisionistaDuplicadaException(String numeroLicencia) {
        super(CODIGO, "La licencia '" + numeroLicencia + "' ya está registrada para otro comisionista");
    }
}
