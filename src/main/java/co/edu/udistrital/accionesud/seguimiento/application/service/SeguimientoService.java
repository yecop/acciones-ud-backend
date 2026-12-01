package co.edu.udistrital.accionesud.seguimiento.application.service;

import co.edu.udistrital.accionesud.seguimiento.application.port.in.EvaluarAlertasUseCase;
import co.edu.udistrital.accionesud.seguimiento.application.port.in.GestionarAlertasUseCase;
import co.edu.udistrital.accionesud.seguimiento.application.port.in.GestionarWatchlistUseCase;
import co.edu.udistrital.accionesud.seguimiento.application.port.out.CatalogoPreciosPort;
import co.edu.udistrital.accionesud.seguimiento.application.port.out.CatalogoPreciosPort.PrecioActual;
import co.edu.udistrital.accionesud.seguimiento.application.port.out.SeguimientoRepositoryPort;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaInactivaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaNoEncontradaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaYaActivaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoEliminadoException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoNoEncontradoException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoYaActivoException;
import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;
import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoPremiumPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Watchlist y alertas de precio para usuarios premium (SCRUM-55).
 *
 * <ul>
 *   <li>El acceso premium se consulta siempre por {@link AccesoPremiumPort}; sin premium responde
 *   403 {@code FUNCION_PREMIUM}.</li>
 *   <li>Cada usuario solo ve y cambia lo suyo: lo ajeno responde 404, sin revelar que existe.</li>
 *   <li>Una alerta que se cumple se desactiva en el mismo UPDATE que la marca como disparada; solo
 *   quien logra ese cambio avisa, así no hay avisos duplicados aunque corran varias pasadas.</li>
 * </ul>
 */
public class SeguimientoService implements GestionarWatchlistUseCase, GestionarAlertasUseCase, EvaluarAlertasUseCase {

    private static final Logger log = LoggerFactory.getLogger(SeguimientoService.class);
    static final String ENTIDAD = "ALERTA_PRECIO";

    private final SeguimientoRepositoryPort repositorio;
    private final CatalogoPreciosPort catalogo;
    private final AccesoPremiumPort premium;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;
    private final PublicadorEventosPort eventos;
    private final Clock reloj;

    public SeguimientoService(SeguimientoRepositoryPort repositorio, CatalogoPreciosPort catalogo,
                              AccesoPremiumPort premium, TransaccionPort transaccion, RegistradorAuditoria auditoria,
                              PublicadorEventosPort eventos, Clock reloj) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.catalogo = Objects.requireNonNull(catalogo);
        this.premium = Objects.requireNonNull(premium);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.eventos = Objects.requireNonNull(eventos);
        this.reloj = Objects.requireNonNull(reloj);
    }

    // ------------------------------------------------------------------ watchlist

    @Override
    public List<ElementoWatchlist> listarWatchlist(UUID inversionistaId) {
        premium.exigirPremium(inversionistaId);
        Map<String, String> monedas = new HashMap<>();
        return repositorio.watchlist(inversionistaId).stream()
                .map(e -> e.conMoneda(moneda(e.ticker(), monedas))).toList();
    }

    @Override
    public ElementoWatchlist agregar(UUID inversionistaId, String ticker) {
        premium.exigirPremium(inversionistaId);
        String simbolo = tickerDelCatalogo(ticker);
        return transaccion.enTransaccion(() -> {
            Optional<ElementoWatchlist> existente = repositorio.elemento(inversionistaId, simbolo);
            if (existente.isPresent()) {
                throw existente.get().activa() ? new ElementoYaActivoException() : new ElementoEliminadoException();
            }
            repositorio.agregar(inversionistaId, simbolo, reloj.instant());
            return conMoneda(repositorio.elemento(inversionistaId, simbolo).orElseThrow());
        });
    }

    @Override
    public ElementoWatchlist cambiarEstadoElemento(UUID inversionistaId, String ticker, boolean activa) {
        premium.exigirPremium(inversionistaId);
        String simbolo = normalizar(ticker);
        return transaccion.enTransaccion(() -> {
            ElementoWatchlist elemento = repositorio.elemento(inversionistaId, simbolo)
                    .orElseThrow(ElementoNoEncontradoException::new);
            if (elemento.activa() != activa) {
                repositorio.cambiarElemento(inversionistaId, simbolo, activa);
            }
            return conMoneda(repositorio.elemento(inversionistaId, simbolo).orElseThrow());
        });
    }

    // ------------------------------------------------------------------ alertas

    @Override
    public List<AlertaPrecio> listarAlertas(UUID inversionistaId) {
        premium.exigirPremium(inversionistaId);
        Map<String, String> monedas = new HashMap<>();
        return repositorio.alertas(inversionistaId).stream()
                .map(a -> a.conMoneda(moneda(a.ticker(), monedas))).toList();
    }

    @Override
    public AlertaPrecio crear(UUID inversionistaId, String ticker, CondicionAlerta condicion, BigDecimal umbral) {
        premium.exigirPremium(inversionistaId);
        String simbolo = tickerDelCatalogo(ticker);
        AlertaPrecio nueva = AlertaPrecio.nueva(inversionistaId, simbolo, condicion, umbral, reloj.instant());
        return transaccion.enTransaccion(() -> {
            // Solo se crean alertas de acciones que el usuario tiene activas en su watchlist.
            repositorio.elemento(inversionistaId, simbolo).filter(ElementoWatchlist::activa)
                    .orElseThrow(ElementoNoEncontradoException::new);
            Optional<AlertaPrecio> existente = repositorio.alertaConRegla(inversionistaId, simbolo, nueva.condicion(),
                    nueva.umbral());
            if (existente.isPresent()) {
                throw existente.get().activa() ? new AlertaYaActivaException() : new AlertaInactivaException();
            }
            repositorio.guardarAlerta(nueva);
            auditoria.exitoso(inversionistaId, "ALERTA_PRECIO_CREADA", ENTIDAD, nueva.id().toString(), detalle(nueva));
            return nueva.conMoneda(moneda(simbolo, new HashMap<>()));
        });
    }

    @Override
    public AlertaPrecio cambiarEstadoAlerta(UUID inversionistaId, UUID alertaId, boolean activa) {
        premium.exigirPremium(inversionistaId);
        return transaccion.enTransaccion(() -> {
            AlertaPrecio alerta = repositorio.alerta(inversionistaId, alertaId)
                    .orElseThrow(AlertaNoEncontradaException::new);
            if (alerta.activa() != activa) {
                repositorio.cambiarAlerta(alertaId, activa);
                auditoria.exitoso(inversionistaId, activa ? "ALERTA_PRECIO_REACTIVADA" : "ALERTA_PRECIO_DESACTIVADA",
                        ENTIDAD, alertaId.toString(), detalle(alerta));
            }
            AlertaPrecio actual = repositorio.alerta(inversionistaId, alertaId).orElseThrow();
            return actual.conMoneda(moneda(actual.ticker(), new HashMap<>()));
        });
    }

    // ------------------------------------------------------------------ evaluación

    @Override
    public int evaluar() {
        List<AlertaPrecio> activas = repositorio.alertasActivas();
        if (activas.isEmpty()) {
            return 0;
        }
        Map<String, List<AlertaPrecio>> porTicker = activas.stream()
                .collect(Collectors.groupingBy(AlertaPrecio::ticker, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, Boolean> esPremium = new HashMap<>();
        int disparadas = 0;
        for (Map.Entry<String, List<AlertaPrecio>> grupo : porTicker.entrySet()) {
            Optional<PrecioActual> precio = precioSinFallar(grupo.getKey());
            if (precio.isEmpty() || precio.get().desactualizado()) {
                continue; // con un dato viejo no se avisa: podría ser un aviso falso
            }
            for (AlertaPrecio alerta : grupo.getValue()) {
                if (alerta.seCumpleCon(precio.get().precio())
                        && esPremium.computeIfAbsent(alerta.inversionistaId(), premium::esPremium)
                        && disparar(alerta, precio.get().precio())) {
                    disparadas++;
                }
            }
        }
        return disparadas;
    }

    private boolean disparar(AlertaPrecio alerta, BigDecimal precio) {
        return transaccion.enTransaccion(() -> {
            // Se vuelve a revisar dentro de la transacción: si la suscripción se canceló después de
            // la lectura inicial, ya no se avisa.
            if (!premium.esPremium(alerta.inversionistaId())) {
                return false;
            }
            if (!repositorio.marcarDisparada(alerta.id(), reloj.instant())) {
                return false;
            }
            Map<String, String> detalle = detalle(alerta);
            detalle.put("precio", precio.toPlainString());
            auditoria.exitoso(null, "ALERTA_PRECIO_DISPARADA", ENTIDAD, alerta.id().toString(), detalle);
            eventos.publicar(new Eventos.AlertaPrecioDisparada(auditoria.metadatosEvento(null),
                    alerta.inversionistaId(), alerta.id(), alerta.ticker(), alerta.condicion().name(), precio));
            return true;
        });
    }

    private Optional<PrecioActual> precioSinFallar(String ticker) {
        try {
            return catalogo.precio(ticker);
        } catch (RuntimeException e) {
            log.warn("Sin cotización de {} para evaluar alertas: {}", ticker, e.getMessage());
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ apoyo

    private ElementoWatchlist conMoneda(ElementoWatchlist elemento) {
        return elemento.conMoneda(moneda(elemento.ticker(), new HashMap<>()));
    }

    private String moneda(String ticker, Map<String, String> yaConsultadas) {
        return yaConsultadas.computeIfAbsent(ticker, t -> catalogo.accion(t)
                .map(CatalogoPreciosPort.AccionCatalogo::moneda).orElse(null));
    }

    private String tickerDelCatalogo(String ticker) {
        String simbolo = normalizar(ticker);
        return catalogo.accion(simbolo).map(CatalogoPreciosPort.AccionCatalogo::ticker)
                .orElseThrow(() -> new ValidacionException("ticker", "no está en el catálogo de acciones"));
    }

    private static String normalizar(String ticker) {
        if (ticker == null || ticker.isBlank()) {
            throw new ValidacionException("ticker", "es obligatorio");
        }
        String simbolo = ticker.trim().toUpperCase(Locale.ROOT);
        if (simbolo.length() > 12) {
            throw new ValidacionException("ticker", "no puede superar 12 caracteres");
        }
        return simbolo;
    }

    private static Map<String, String> detalle(AlertaPrecio alerta) {
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("inversionistaId", alerta.inversionistaId().toString());
        detalle.put("ticker", alerta.ticker());
        detalle.put("condicion", alerta.condicion().name());
        detalle.put("umbral", alerta.umbral().toPlainString());
        return detalle;
    }
}
