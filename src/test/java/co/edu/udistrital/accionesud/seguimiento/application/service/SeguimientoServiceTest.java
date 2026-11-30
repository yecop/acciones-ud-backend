package co.edu.udistrital.accionesud.seguimiento.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.seguimiento.application.port.out.CatalogoPreciosPort.PrecioActual;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaInactivaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaNoEncontradaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.AlertaYaActivaException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoEliminadoException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoNoEncontradoException;
import co.edu.udistrital.accionesud.seguimiento.domain.exception.ElementoYaActivoException;
import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;
import co.edu.udistrital.accionesud.seguimiento.domain.model.ElementoWatchlist;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.FuncionPremiumRequeridaException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.premium.AccesoPremiumEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Reglas de SCRUM-55 con el fake del puerto premium y un repositorio en memoria. */
@DisplayName("SeguimientoService")
class SeguimientoServiceTest {

    private SeguimientoEnMemoria memoria;
    private AccesoPremiumEnMemoriaAdapter premium;
    private AuditoriaEnMemoriaAdapter auditoria;
    private final List<EventoDominio> eventos = new CopyOnWriteArrayList<>();
    private SeguimientoService servicio;
    private UUID laura;
    private UUID mateo;

    @BeforeEach
    void preparar() {
        memoria = new SeguimientoEnMemoria();
        premium = new AccesoPremiumEnMemoriaAdapter();
        auditoria = new AuditoriaEnMemoriaAdapter();
        Clock reloj = Clock.fixed(Instant.parse("2026-11-29T15:00:00Z"), ZoneOffset.UTC);
        servicio = new SeguimientoService(memoria, memoria, premium, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, () -> "trace-alertas", reloj), eventos::add, reloj);
        laura = UUID.randomUUID();
        mateo = UUID.randomUUID();
        premium.otorgar(laura);
        premium.otorgar(mateo);
    }

    /** Crea la alerta; a un usuario premium se le agrega antes la acción a la watchlist si no estaba. */
    private AlertaPrecio alerta(UUID usuario, String ticker, CondicionAlerta condicion, String precio) {
        String simbolo = ticker.trim().toUpperCase(java.util.Locale.ROOT);
        if (premium.esPremium(usuario) && memoria.elemento(usuario, simbolo).isEmpty()) {
            memoria.agregar(usuario, simbolo, Instant.parse("2026-11-29T14:00:00Z"));
        }
        return servicio.crear(usuario, ticker, condicion, new BigDecimal(precio));
    }

    // ------------------------------------------------------------------ premium y propiedad

    @Test
    void sinPremiumRecibeElErrorFuncional() {
        UUID basico = UUID.randomUUID();

        assertThatThrownBy(() -> servicio.listarWatchlist(basico)).isInstanceOf(FuncionPremiumRequeridaException.class);
        assertThatThrownBy(() -> servicio.agregar(basico, "AAPL")).isInstanceOf(FuncionPremiumRequeridaException.class);
        assertThatThrownBy(() -> servicio.listarAlertas(basico)).isInstanceOf(FuncionPremiumRequeridaException.class);
        assertThatThrownBy(() -> alerta(basico, "AAPL", CondicionAlerta.POR_ENCIMA, "200"))
                .isInstanceOf(FuncionPremiumRequeridaException.class);
        assertThat(memoria.elementos).isEmpty();
        assertThat(memoria.alertas).isEmpty();
    }

    @Test
    void cadaUsuarioSoloAdministraLoSuyo() {
        servicio.agregar(laura, "AAPL");
        AlertaPrecio deLaura = alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "200");

        assertThat(servicio.listarWatchlist(mateo)).isEmpty();
        assertThat(servicio.listarAlertas(mateo)).isEmpty();
        assertThatThrownBy(() -> servicio.cambiarEstadoAlerta(mateo, deLaura.id(), false))
                .isInstanceOf(AlertaNoEncontradaException.class);
        assertThatThrownBy(() -> servicio.cambiarEstadoElemento(mateo, "AAPL", false))
                .isInstanceOf(ElementoNoEncontradoException.class);
        assertThat(memoria.alertas.get(deLaura.id()).activa()).isTrue();
    }

    // ------------------------------------------------------------------ watchlist

    @Test
    void agregaEliminaYReactivaUnElementoConSuMoneda() {
        ElementoWatchlist agregado = servicio.agregar(laura, " sap ");
        assertThat(agregado.ticker()).isEqualTo("SAP");
        assertThat(agregado.moneda()).isEqualTo("EUR");

        assertThat(servicio.cambiarEstadoElemento(laura, "SAP", false).activa()).isFalse();
        assertThatThrownBy(() -> servicio.agregar(laura, "SAP")).isInstanceOf(ElementoEliminadoException.class);
        assertThat(servicio.cambiarEstadoElemento(laura, "sap", true).activa()).isTrue();
        assertThatThrownBy(() -> servicio.agregar(laura, "SAP")).isInstanceOf(ElementoYaActivoException.class);
        assertThat(servicio.listarWatchlist(laura)).singleElement().extracting(ElementoWatchlist::moneda)
                .isEqualTo("EUR");
    }

    @Test
    void soloAceptaAccionesDelCatalogo() {
        assertThatThrownBy(() -> servicio.agregar(laura, "ZZZZ")).isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> servicio.agregar(laura, " ")).isInstanceOf(ValidacionException.class);
    }

    // ------------------------------------------------------------------ alertas

    @Test
    void creaUnaAlertaNormalizandoElPrecioYLaAudita() {
        AlertaPrecio a = alerta(laura, "aapl", CondicionAlerta.POR_ENCIMA, "190");

        assertThat(a.ticker()).isEqualTo("AAPL");
        assertThat(a.umbral()).isEqualByComparingTo("190.00");
        assertThat(a.umbral().toPlainString()).isEqualTo("190.00");
        assertThat(a.moneda()).isEqualTo("USD");
        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion).containsExactly("ALERTA_PRECIO_CREADA");
    }

    @Test
    void laMismaReglaNoSeRepite() {
        AlertaPrecio a = alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "190.00");

        assertThatThrownBy(() -> alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "190"))
                .isInstanceOf(AlertaYaActivaException.class);
        servicio.cambiarEstadoAlerta(laura, a.id(), false);
        assertThatThrownBy(() -> alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "190"))
                .isInstanceOf(AlertaInactivaException.class);
        assertThat(alerta(laura, "AAPL", CondicionAlerta.POR_DEBAJO, "190").activa()).isTrue();
    }

    @Test
    void validaElPrecioObjetivo() {
        assertThatThrownBy(() -> alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "0"))
                .isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "-1"))
                .isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "1.123456"))
                .isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> servicio.crear(laura, "AAPL", null, BigDecimal.TEN))
                .isInstanceOf(ValidacionException.class);
    }

    // ------------------------------------------------------------------ evaluación

    @Test
    void unaAlertaCumplidaAvisaUnaSolaVezAunqueElPrecioSigaSobreElUmbral() {
        AlertaPrecio sube = alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "190");
        AlertaPrecio baja = alerta(laura, "AAPL", CondicionAlerta.POR_DEBAJO, "150");
        memoria.precios.put("AAPL", new PrecioActual(new BigDecimal("191.20"), false));

        assertThat(servicio.evaluar()).isEqualTo(1);
        assertThat(servicio.evaluar()).isZero();

        assertThat(memoria.alertas.get(sube.id()).activa()).isFalse();
        assertThat(memoria.alertas.get(sube.id()).ultimaActivacionEn()).isNotNull();
        assertThat(memoria.alertas.get(baja.id()).activa()).isTrue();
        assertThat(eventos).singleElement().isInstanceOfSatisfying(Eventos.AlertaPrecioDisparada.class, e -> {
            assertThat(e.usuarioId()).isEqualTo(laura);
            assertThat(e.alertaId()).isEqualTo(sube.id());
            assertThat(e.ticker()).isEqualTo("AAPL");
            assertThat(e.condicion()).isEqualTo("POR_ENCIMA");
            assertThat(e.precio()).isEqualByComparingTo("191.20");
        });
        RegistroAuditoria disparo = auditoria.registros().get(auditoria.registros().size() - 1);
        assertThat(disparo.accion()).isEqualTo("ALERTA_PRECIO_DISPARADA");
        assertThat(disparo.actorId()).isNull();
        assertThat(disparo.detalle()).containsEntry("precio", "191.20");
    }

    @Test
    void reactivarVuelveAArmarLaAlerta() {
        AlertaPrecio a = alerta(laura, "AAPL", CondicionAlerta.POR_DEBAJO, "150");
        memoria.precios.put("AAPL", new PrecioActual(new BigDecimal("150.00"), false));
        servicio.evaluar();

        servicio.cambiarEstadoAlerta(laura, a.id(), true);

        assertThat(servicio.evaluar()).isEqualTo(1);
        assertThat(eventos).hasSize(2);
    }

    @Test
    void noAvisaConPreciosDesactualizadosNiSinCotizacionNiSinPremium() {
        alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "100");
        alerta(mateo, "MSFT", CondicionAlerta.POR_ENCIMA, "100");
        alerta(mateo, "SAP", CondicionAlerta.POR_ENCIMA, "100");
        memoria.precios.put("AAPL", new PrecioActual(new BigDecimal("500"), true));
        memoria.precios.put("SAP", new PrecioActual(new BigDecimal("500"), false));
        premium.revocar(mateo);

        assertThat(servicio.evaluar()).isZero();
        assertThat(eventos).isEmpty();
        assertThat(memoria.alertasActivas()).hasSize(3);
    }

    @Test
    void soloSeCreanAlertasDeAccionesActivasEnLaWatchlist() {
        assertThatThrownBy(() -> servicio.crear(laura, "AAPL", CondicionAlerta.POR_ENCIMA, new BigDecimal("200")))
                .isInstanceOf(ElementoNoEncontradoException.class);

        servicio.agregar(laura, "AAPL");
        servicio.cambiarEstadoElemento(laura, "AAPL", false);
        assertThatThrownBy(() -> servicio.crear(laura, "AAPL", CondicionAlerta.POR_ENCIMA, new BigDecimal("200")))
                .isInstanceOf(ElementoNoEncontradoException.class);
        assertThat(memoria.alertas).isEmpty();

        servicio.cambiarEstadoElemento(laura, "AAPL", true);
        assertThat(servicio.crear(laura, "AAPL", CondicionAlerta.POR_ENCIMA, new BigDecimal("200")).activa()).isTrue();
    }

    @Test
    void siElPremiumSeRevocaEntreLaLecturaYElDisparoNoSeAvisa() {
        alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "100");
        memoria.precios.put("AAPL", new PrecioActual(new BigDecimal("500"), false));
        // Primera consulta (al leer las alertas): premium; la de dentro de la transacción: ya no.
        AccesoPremiumEnMemoriaAdapter cambiante = new AccesoPremiumEnMemoriaAdapter() {
            private int consultas;

            @Override
            public boolean esPremium(UUID usuarioId) {
                return ++consultas == 1;
            }
        };
        Clock reloj = Clock.fixed(Instant.parse("2026-11-29T15:00:00Z"), ZoneOffset.UTC);
        SeguimientoService conRevocacion = new SeguimientoService(memoria, memoria, cambiante,
                new TransaccionLocalAdapter(), new RegistradorAuditoria(auditoria, () -> "trace-alertas", reloj),
                eventos::add, reloj);

        assertThat(conRevocacion.evaluar()).isZero();
        assertThat(eventos).isEmpty();
        assertThat(memoria.alertasActivas()).hasSize(1);
    }

    @Test
    void unaAlertaDesactivadaNoSeEvalua() {
        AlertaPrecio a = alerta(laura, "AAPL", CondicionAlerta.POR_ENCIMA, "100");
        servicio.cambiarEstadoAlerta(laura, a.id(), false);
        memoria.precios.put("AAPL", new PrecioActual(new BigDecimal("500"), false));

        assertThat(servicio.evaluar()).isZero();
        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion)
                .containsExactly("ALERTA_PRECIO_CREADA", "ALERTA_PRECIO_DESACTIVADA");
    }
}
