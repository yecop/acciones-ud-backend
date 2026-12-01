package co.edu.udistrital.accionesud.reportes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

public class ReporteNoEncontradoException extends DomainException {
    public ReporteNoEncontradoException() {
        super("REPORTE_NO_ENCONTRADO", "No se encontró el recurso solicitado");
    }
}
