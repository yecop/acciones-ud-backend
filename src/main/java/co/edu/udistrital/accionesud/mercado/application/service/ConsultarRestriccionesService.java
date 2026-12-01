package co.edu.udistrital.accionesud.mercado.application.service;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarRestriccionesUseCase;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercadoListado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RestriccionesMercadoRepositoryPort;

import java.util.List;
import java.util.Objects;

/** Caso de uso de lectura de restricciones de mercado. */
public final class ConsultarRestriccionesService implements ConsultarRestriccionesUseCase {

    private final RestriccionesMercadoRepositoryPort repositorio;

    public ConsultarRestriccionesService(RestriccionesMercadoRepositoryPort repositorio) {
        this.repositorio = Objects.requireNonNull(repositorio);
    }

    @Override
    public List<RestriccionMercadoListado> listarTodas() {
        return repositorio.listarTodas();
    }
}
