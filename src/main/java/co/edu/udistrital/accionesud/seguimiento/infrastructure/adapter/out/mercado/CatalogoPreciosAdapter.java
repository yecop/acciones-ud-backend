package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.out.mercado;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarAccionesUseCase;
import co.edu.udistrital.accionesud.mercado.domain.exception.AccionNoEncontradaException;
import co.edu.udistrital.accionesud.mercado.domain.model.CotizacionVigente;
import co.edu.udistrital.accionesud.seguimiento.application.port.out.CatalogoPreciosPort;
import co.edu.udistrital.accionesud.shared.domain.exception.DomainException;

import java.util.Objects;
import java.util.Optional;

/** Lee el catálogo y la cotización en caché del módulo de mercado; nunca llama al proveedor. */
public class CatalogoPreciosAdapter implements CatalogoPreciosPort {

    private final ConsultarAccionesUseCase acciones;

    public CatalogoPreciosAdapter(ConsultarAccionesUseCase acciones) {
        this.acciones = Objects.requireNonNull(acciones);
    }

    @Override
    public Optional<AccionCatalogo> accion(String ticker) {
        try {
            var accion = acciones.obtener(ticker).accion();
            return Optional.of(new AccionCatalogo(accion.ticker(), accion.nombre(), accion.moneda()));
        } catch (AccionNoEncontradaException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<PrecioActual> precio(String ticker) {
        try {
            CotizacionVigente vigente = acciones.obtenerCotizacion(ticker);
            return Optional.of(new PrecioActual(vigente.cotizacion().precio(), vigente.desactualizada()));
        } catch (DomainException e) {
            return Optional.empty();
        }
    }
}
