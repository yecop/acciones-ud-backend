package co.edu.udistrital.accionesud.ordenes.application.port.in;

import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudLiquidacionComision;

/**
 * Liquida y persiste la comisión de una transacciónconfirmada (SCRUM-45).
 *
 * <p>El flujo de confirmación de SCRUM-43 debe invocar este puerto cuando se integre; SCRUM-45 no
 * modifica ese flujo ni crea transacciones.</p>
 */
public interface LiquidarComisionUseCase {

    ResultadoLiquidacionComision liquidar(SolicitudLiquidacionComision solicitud);
}
