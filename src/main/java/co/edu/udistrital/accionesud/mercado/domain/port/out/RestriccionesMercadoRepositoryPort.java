package co.edu.udistrital.accionesud.mercado.domain.port.out;

import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercadoListado;

import java.util.List;

/** Lectura de todas las restricciones de mercado, incluidas las dadas de baja. */
public interface RestriccionesMercadoRepositoryPort {

    List<RestriccionMercadoListado> listarTodas();
}
