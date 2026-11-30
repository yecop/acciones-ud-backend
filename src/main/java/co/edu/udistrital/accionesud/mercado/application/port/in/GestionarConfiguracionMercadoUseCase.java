package co.edu.udistrital.accionesud.mercado.application.port.in;

import co.edu.udistrital.accionesud.mercado.application.dto.ResultadoConfiguracionMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudFeriadoMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudHorarioMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudRestriccionMercado;

import java.util.UUID;

/** Operaciones protegidas para administrar horarios, feriados y restricciones. */
public interface GestionarConfiguracionMercadoUseCase {

    ResultadoConfiguracionMercado actualizarHorario(SolicitudHorarioMercado solicitud, UUID actorId);

    ResultadoConfiguracionMercado agregarFeriado(SolicitudFeriadoMercado solicitud, UUID actorId);

    ResultadoConfiguracionMercado eliminarFeriado(String codigo, String fecha, UUID actorId);

    ResultadoConfiguracionMercado agregarRestriccion(SolicitudRestriccionMercado solicitud, UUID actorId);

    ResultadoConfiguracionMercado desactivarRestriccion(String codigo, String id, UUID actorId);
}
