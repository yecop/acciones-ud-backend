package co.edu.udistrital.accionesud.mercado.application.port.in;

import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercadoListado;

import java.util.List;

/** Consulta todas las restricciones guardadas para los mercados. */
public interface ConsultarRestriccionesUseCase {

    List<RestriccionMercadoListado> listarTodas();
}
