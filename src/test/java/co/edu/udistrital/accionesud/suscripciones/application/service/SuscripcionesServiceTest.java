package co.edu.udistrital.accionesud.suscripciones.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import co.edu.udistrital.accionesud.suscripciones.application.dto.CheckoutSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion.Tipo;
import co.edu.udistrital.accionesud.suscripciones.application.dto.ResultadoEvento;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.EstadoSesion;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.SuscripcionesRepositoryPort.EstadoPago;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PagoEnProcesoException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoConfiguradaException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PlanNoEncontradoException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.SuscripcionYaActivaException;
import co.edu.udistrital.accionesud.suscripciones.domain.model.EstadoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Reglas de SCRUM-54 con repositorio y pasarela en memoria. */
@DisplayName("SuscripcionesService")
class SuscripcionesServiceTest {

    private static final String TRACE = "trace-suscripciones";

    /** Reloj que avanza un segundo en cada lectura para que fin > inicio. */
    static final class RelojQueAvanza extends Clock {
        private Instant ahora = Instant.parse("2026-11-29T15:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zona) {
            return this;
        }

        @Override
        public Instant instant() {
            ahora = ahora.plus(Duration.ofSeconds(1));
            return ahora;
        }
    }

    private SuscripcionesEnMemoria memoria;
    private AuditoriaEnMemoriaAdapter auditoria;
    private final List<EventoDominio> eventos = new CopyOnWriteArrayList<>();
    private SuscripcionesService servicio;
    private UUID laura;
    private int contadorEventos;

    @BeforeEach
    void preparar() {
        memoria = new SuscripcionesEnMemoria();
        auditoria = new AuditoriaEnMemoriaAdapter();
        Clock reloj = new RelojQueAvanza();
        servicio = new SuscripcionesService(memoria, memoria, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, () -> TRACE, reloj), eventos::add, reloj);
        laura = UUID.randomUUID();
        memoria.inversionistas.add(laura);
    }

    private String nuevoEvento() {
        return "evt_" + (++contadorEventos);
    }

    private EventoSuscripcion evento(String id, Tipo tipo, Suscripcion s, String sub, String estado, String factura,
                                     long centavos) {
        return new EventoSuscripcion("STRIPE_SUSCRIPCIONES", id, tipo, s == null ? null : s.id(), sub,
                s == null ? null : s.sesionPagoId(), estado, factura, centavos, "usd", null);
    }

    private Suscripcion activa() {
        Suscripcion s = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        servicio.procesar(evento(nuevoEvento(), Tipo.ACTIVADA, s, "sub_1", null, "in_1", 1200));
        return memoria.suscripciones.get(s.id());
    }

    private List<String> estadosPublicados() {
        return eventos.stream().map(e -> ((Eventos.SuscripcionActualizada) e).estado()).toList();
    }

    // ------------------------------------------------------------------ pago

    @Test
    void iniciarElPagoCreaUnaPendienteConSuSesionYNoDaPremiumTodavia() {
        CheckoutSuscripcion checkout = servicio.iniciarPago(laura, "mensual");

        Suscripcion s = checkout.suscripcion();
        assertThat(s.estado()).isEqualTo(EstadoSuscripcion.PENDIENTE);
        assertThat(s.plan().codigo()).isEqualTo("MENSUAL");
        assertThat(checkout.urlPago()).startsWith("https://checkout.stripe.test/");
        assertThat(memoria.suscripciones.get(s.id()).sesionPagoId()).isEqualTo("cs_" + s.id());
        assertThat(memoria.sesionesCreadas).singleElement().satisfies(sol -> {
            assertThat(sol.intervalo()).isEqualTo("month");
            assertThat(sol.precio()).isEqualByComparingTo("12.00");
        });
        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion)
                .containsExactly("SUSCRIPCION_PAGO_INICIADO");
        assertThat(eventos).isEmpty();
    }

    @Test
    void unErrorTransitorioDeStripeAlConsultarNoCancelaLaPendienteNiCreaOtra() {
        Suscripcion pendiente = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        memoria.fallaAlConsultar = new PasarelaSuscripcionesNoDisponibleException("Stripe respondió 500");

        assertThatThrownBy(() -> servicio.iniciarPago(laura, "MENSUAL"))
                .isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);

        assertThat(memoria.suscripciones).hasSize(1);
        assertThat(memoria.suscripciones.get(pendiente.id()).estado()).isEqualTo(EstadoSuscripcion.PENDIENTE);
        assertThat(memoria.sesionesCreadas).hasSize(1);
        assertThat(memoria.expiradas).isEmpty();
    }

    @Test
    void siStripeFallaAlCrearLaSesionNoQuedaPendienteNiAuditoria() {
        memoria.fallaAlCrear = new PasarelaSuscripcionesNoDisponibleException("Stripe respondió 502");

        assertThatThrownBy(() -> servicio.iniciarPago(laura, "MENSUAL"))
                .isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);

        assertThat(memoria.suscripciones).isEmpty();
        assertThat(servicio.actual(laura)).isEmpty();
        assertThat(auditoria.registros()).isEmpty();

        // Cuando Stripe vuelve, el pago se inicia normal.
        memoria.fallaAlCrear = null;
        assertThat(servicio.iniciarPago(laura, "MENSUAL").suscripcion().estado())
                .isEqualTo(EstadoSuscripcion.PENDIENTE);
        assertThat(memoria.suscripciones).hasSize(1);
    }

    @Test
    void siStripeFallaAlRecrearUnaSesionVencidaLaPendienteQuedaTerminada() {
        Suscripcion vieja = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        memoria.sesiones.put(vieja.sesionPagoId(), EstadoSesion.VENCIDA);
        memoria.fallaAlCrear = new PasarelaSuscripcionesNoDisponibleException("Stripe respondió 502");

        assertThatThrownBy(() -> servicio.iniciarPago(laura, "MENSUAL"))
                .isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);

        assertThat(memoria.suscripciones).hasSize(1);
        assertThat(memoria.suscripciones.get(vieja.id()).estado()).isNotEqualTo(EstadoSuscripcion.PENDIENTE);
        assertThat(servicio.actual(laura).map(Suscripcion::estado)).isNotEqualTo(java.util.Optional.of(EstadoSuscripcion.PENDIENTE));
    }

    @Test
    void repetirElPagoDelMismoPlanRetomaLaSesionAbierta() {
        CheckoutSuscripcion primero = servicio.iniciarPago(laura, "MENSUAL");

        CheckoutSuscripcion segundo = servicio.iniciarPago(laura, "MENSUAL");

        assertThat(segundo.suscripcion().id()).isEqualTo(primero.suscripcion().id());
        assertThat(segundo.urlPago()).isEqualTo(primero.urlPago());
        assertThat(memoria.sesionesCreadas).hasSize(1);
        assertThat(memoria.suscripciones).hasSize(1);
    }

    @Test
    void siLaSesionVencioSeEmpiezaOtraSuscripcion() {
        Suscripcion primera = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        memoria.sesiones.put("cs_" + primera.id(), EstadoSesion.VENCIDA);

        Suscripcion segunda = servicio.iniciarPago(laura, "MENSUAL").suscripcion();

        assertThat(segunda.id()).isNotEqualTo(primera.id());
        assertThat(memoria.suscripciones.get(primera.id()).estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
        assertThat(memoria.sesionesCreadas).hasSize(2);
    }

    @Test
    void siLaSesionYaSePagoNoAbreOtra() {
        Suscripcion primera = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        memoria.sesiones.put("cs_" + primera.id(), EstadoSesion.COMPLETADA);

        assertThatThrownBy(() -> servicio.iniciarPago(laura, "MENSUAL")).isInstanceOf(PagoEnProcesoException.class);
        assertThat(memoria.sesionesCreadas).hasSize(1);
    }

    @Test
    void cambiarDePlanCancelaLaPendienteAnteriorYCierraSuSesion() {
        Suscripcion mensual = servicio.iniciarPago(laura, "MENSUAL").suscripcion();

        Suscripcion anual = servicio.iniciarPago(laura, "ANUAL").suscripcion();

        assertThat(anual.plan().codigo()).isEqualTo("ANUAL");
        assertThat(memoria.suscripciones.get(mensual.id()).estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
        assertThat(memoria.expiradas).containsExactly("cs_" + mensual.id());
    }

    @Test
    void conUnaSuscripcionActivaNoSePagaOtra() {
        activa();

        assertThatThrownBy(() -> servicio.iniciarPago(laura, "ANUAL")).isInstanceOf(SuscripcionYaActivaException.class);
    }

    @Test
    void validaPlanYPasarela() {
        assertThatThrownBy(() -> servicio.iniciarPago(laura, "SEMANAL")).isInstanceOf(PlanNoEncontradoException.class);
        memoria.configurada = false;
        assertThatThrownBy(() -> servicio.iniciarPago(laura, "MENSUAL"))
                .isInstanceOf(PasarelaSuscripcionesNoConfiguradaException.class);
        assertThat(memoria.suscripciones).isEmpty();
    }

    // ------------------------------------------------------------------ avisos

    @Test
    void elAvisoDeCheckoutPagadoActivaRegistraElPagoYPublica() {
        Suscripcion s = activa();

        assertThat(s.estado()).isEqualTo(EstadoSuscripcion.ACTIVA);
        assertThat(s.proveedorSuscripcionId()).isEqualTo("sub_1");
        assertThat(memoria.pagos).singleElement().satisfies(p -> {
            assertThat(p.estado()).isEqualTo(EstadoPago.APROBADO);
            assertThat(p.monto()).isEqualByComparingTo("12.00");
            assertThat(p.referencia()).isEqualTo("in_1");
        });
        assertThat(estadosPublicados()).containsExactly("ACTIVA");
        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion)
                .contains("SUSCRIPCION_PAGO_APROBADO", "SUSCRIPCION_ACTIVA");
    }

    @Test
    void unAvisoRepetidoNoDuplicaPagosNiCambios() {
        Suscripcion s = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        EventoSuscripcion aviso = evento("evt_dup", Tipo.ACTIVADA, s, "sub_1", null, "in_1", 1200);

        assertThat(servicio.procesar(aviso)).isEqualTo(ResultadoEvento.PROCESADO);
        assertThat(servicio.procesar(aviso)).isEqualTo(ResultadoEvento.REPETIDO);

        assertThat(memoria.pagos).hasSize(1);
        assertThat(estadosPublicados()).containsExactly("ACTIVA");
    }

    @Test
    void laFacturaDelCheckoutYSuAvisoInvoicePaidSonUnSoloPago() {
        Suscripcion s = activa();

        servicio.procesar(evento(nuevoEvento(), Tipo.PAGO_APROBADO, null, "sub_1", null, "in_1", 1200));

        assertThat(memoria.pagos).hasSize(1);
        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.ACTIVA);
    }

    @Test
    void unaRenovacionSeEncuentraPorElIdDeStripeYRegistraOtroPago() {
        Suscripcion s = activa();
        Instant fin = Instant.parse("2027-01-29T15:00:00Z");

        servicio.procesar(new EventoSuscripcion("STRIPE_SUSCRIPCIONES", nuevoEvento(), Tipo.PAGO_APROBADO, null,
                "sub_1", null, null, "in_2", 1200, "usd", fin));

        assertThat(memoria.pagos).extracting(SuscripcionesEnMemoria.Pago::referencia).containsExactly("in_1", "in_2");
        assertThat(memoria.suscripciones.get(s.id()).terminaEn()).isEqualTo(fin);
    }

    @Test
    void unCobroFallidoYLaMorosidadLaVencenYElPagoLaReactiva() {
        Suscripcion s = activa();

        servicio.procesar(evento(nuevoEvento(), Tipo.PAGO_RECHAZADO, null, "sub_1", null, "in_2", 1200));
        servicio.procesar(evento(nuevoEvento(), Tipo.ESTADO_ACTUALIZADO, null, "sub_1", "past_due", null, -1));
        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.VENCIDA);

        servicio.procesar(evento(nuevoEvento(), Tipo.ESTADO_ACTUALIZADO, null, "sub_1", "active", null, -1));

        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.ACTIVA);
        assertThat(memoria.pagos).extracting(SuscripcionesEnMemoria.Pago::estado)
                .containsExactly(EstadoPago.APROBADO, EstadoPago.RECHAZADO);
        assertThat(estadosPublicados()).containsExactly("ACTIVA", "VENCIDA", "ACTIVA");
    }

    @Test
    void cuandoStripeLaTerminaQuedaCanceladaYUnAvisoAtrasadoNoLaReactiva() {
        Suscripcion s = activa();

        servicio.procesar(evento(nuevoEvento(), Tipo.CANCELADA, null, "sub_1", "canceled", null, -1));
        servicio.procesar(evento(nuevoEvento(), Tipo.ESTADO_ACTUALIZADO, null, "sub_1", "active", null, -1));
        servicio.procesar(evento(nuevoEvento(), Tipo.PAGO_APROBADO, null, "sub_1", null, "in_9", 1200));

        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
        assertThat(estadosPublicados()).containsExactly("ACTIVA", "CANCELADA");
    }

    @Test
    void unaSesionVencidaCancelaLaPendiente() {
        Suscripcion s = servicio.iniciarPago(laura, "MENSUAL").suscripcion();
        Suscripcion guardada = memoria.suscripciones.get(s.id());

        servicio.procesar(evento(nuevoEvento(), Tipo.CHECKOUT_VENCIDO, guardada, null, null, null, -1));

        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
    }

    @Test
    void avisosSinSuscripcionOIgnorados() {
        assertThat(servicio.procesar(evento(nuevoEvento(), Tipo.PAGO_APROBADO, null, "sub_otro", null, "in_x", 100)))
                .isEqualTo(ResultadoEvento.SIN_SUSCRIPCION);
        assertThat(servicio.procesar(evento(nuevoEvento(), Tipo.IGNORADO, null, null, null, null, -1)))
                .isEqualTo(ResultadoEvento.IGNORADO);
        assertThat(memoria.pagos).isEmpty();
    }

    // ------------------------------------------------------------------ cancelación

    @Test
    void cancelarUnaActivaLaCancelaEnStripeYDejaDeSerPremium() {
        Suscripcion s = activa();

        Suscripcion cancelada = servicio.cancelar(laura).orElseThrow();

        assertThat(cancelada.estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
        assertThat(cancelada.terminaEn()).isNotNull();
        assertThat(memoria.canceladasEnStripe).containsExactly("sub_1");
        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
        assertThat(estadosPublicados()).containsExactly("ACTIVA", "CANCELADA");
        RegistroAuditoria registro = auditoria.registros().get(auditoria.registros().size() - 1);
        assertThat(registro.actorId()).isEqualTo(laura);
        assertThat(registro.detalle()).containsEntry("motivo", "SOLICITUD_DEL_INVERSIONISTA");
    }

    @Test
    void siStripeFallaAlCancelarNoCambiaNada() {
        Suscripcion s = activa();
        memoria.fallaAlCancelar = new PasarelaSuscripcionesNoDisponibleException("caída");

        assertThatThrownBy(() -> servicio.cancelar(laura)).isInstanceOf(PasarelaSuscripcionesNoDisponibleException.class);

        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.ACTIVA);
    }

    @Test
    void cancelarUnaPendienteCierraSuSesionYSinSuscripcionNoHaceNada() {
        assertThat(servicio.cancelar(laura)).isEmpty();
        Suscripcion s = servicio.iniciarPago(laura, "MENSUAL").suscripcion();

        servicio.cancelar(laura);

        assertThat(memoria.suscripciones.get(s.id()).estado()).isEqualTo(EstadoSuscripcion.CANCELADA);
        assertThat(memoria.expiradas).containsExactly("cs_" + s.id());
        assertThat(memoria.canceladasEnStripe).isEmpty();
        assertThat(servicio.actual(laura)).get().extracting(Suscripcion::estado).isEqualTo(EstadoSuscripcion.CANCELADA);
    }
}
