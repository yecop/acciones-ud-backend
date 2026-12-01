package co.edu.udistrital.accionesud.seguimiento.application.service;

import co.edu.udistrital.accionesud.seguimiento.application.port.out.CatalogoPreciosPort;
import co.edu.udistrital.accionesud.seguimiento.application.port.out.SeguimientoRepositoryPort;
import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;
import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Repositorio y catálogo en memoria para probar las reglas de SCRUM-55. */
class SeguimientoEnMemoria implements SeguimientoRepositoryPort, CatalogoPreciosPort {

    final Map<String, ElementoWatchlist> elementos = new LinkedHashMap<>();
    final Map<UUID, AlertaPrecio> alertas = new LinkedHashMap<>();
    final Map<String, PrecioActual> precios = new HashMap<>();
    final List<String> catalogo = new ArrayList<>(List.of("AAPL", "MSFT", "SAP"));

    private static String clave(UUID inversionista, String ticker) {
        return inversionista + ":" + ticker;
    }

    // ------------------------------------------------------------------ catálogo

    @Override
    public Optional<AccionCatalogo> accion(String ticker) {
        return catalogo.contains(ticker)
                ? Optional.of(new AccionCatalogo(ticker, "Empresa " + ticker, "SAP".equals(ticker) ? "EUR" : "USD"))
                : Optional.empty();
    }

    @Override
    public Optional<PrecioActual> precio(String ticker) {
        return Optional.ofNullable(precios.get(ticker));
    }

    // ------------------------------------------------------------------ watchlist

    @Override
    public List<ElementoWatchlist> watchlist(UUID inversionistaId) {
        return elementos.entrySet().stream().filter(e -> e.getKey().startsWith(inversionistaId + ":"))
                .map(Map.Entry::getValue).toList();
    }

    @Override
    public Optional<ElementoWatchlist> elemento(UUID inversionistaId, String ticker) {
        return Optional.ofNullable(elementos.get(clave(inversionistaId, ticker)));
    }

    @Override
    public void agregar(UUID inversionistaId, String ticker, Instant ahora) {
        elementos.put(clave(inversionistaId, ticker), new ElementoWatchlist(ticker, "Empresa " + ticker, true, ahora,
                null));
    }

    @Override
    public void cambiarElemento(UUID inversionistaId, String ticker, boolean activa) {
        elementos.computeIfPresent(clave(inversionistaId, ticker),
                (k, e) -> new ElementoWatchlist(e.ticker(), e.nombre(), activa, e.agregadoEn(), null));
    }

    // ------------------------------------------------------------------ alertas

    @Override
    public List<AlertaPrecio> alertas(UUID inversionistaId) {
        return alertas.values().stream().filter(a -> a.inversionistaId().equals(inversionistaId)).toList();
    }

    @Override
    public Optional<AlertaPrecio> alerta(UUID inversionistaId, UUID alertaId) {
        return Optional.ofNullable(alertas.get(alertaId)).filter(a -> a.inversionistaId().equals(inversionistaId));
    }

    @Override
    public Optional<AlertaPrecio> alertaConRegla(UUID inversionistaId, String ticker, CondicionAlerta condicion,
                                                 BigDecimal umbral) {
        return alertas(inversionistaId).stream().filter(a -> a.ticker().equals(ticker) && a.condicion() == condicion
                && a.umbral().compareTo(umbral) == 0).findFirst();
    }

    @Override
    public void guardarAlerta(AlertaPrecio alerta) {
        alertas.put(alerta.id(), alerta);
    }

    @Override
    public void cambiarAlerta(UUID alertaId, boolean activa) {
        alertas.computeIfPresent(alertaId, (k, a) -> new AlertaPrecio(a.id(), a.inversionistaId(), a.ticker(),
                a.condicion(), a.umbral(), activa, a.creadaEn(), a.ultimaActivacionEn(), null));
    }

    @Override
    public List<AlertaPrecio> alertasActivas() {
        return alertas.values().stream().filter(AlertaPrecio::activa).toList();
    }

    @Override
    public boolean marcarDisparada(UUID alertaId, Instant cuando) {
        AlertaPrecio a = alertas.get(alertaId);
        if (a == null || !a.activa()) {
            return false;
        }
        alertas.put(alertaId, new AlertaPrecio(a.id(), a.inversionistaId(), a.ticker(), a.condicion(), a.umbral(),
                false, a.creadaEn(), cuando, null));
        return true;
    }
}
