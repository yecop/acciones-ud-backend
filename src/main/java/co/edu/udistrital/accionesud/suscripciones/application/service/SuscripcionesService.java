package co.edu.udistrital.accionesud.suscripciones.application.service;

import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.suscripciones.application.dto.CheckoutSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.EventoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.application.dto.ResultadoEvento;
import co.edu.udistrital.accionesud.suscripciones.application.port.in.GestionarSuscripcionUseCase;
import co.edu.udistrital.accionesud.suscripciones.application.port.in.ProcesarEventoSuscripcionUseCase;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.EstadoSesion;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.SesionCheckout;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort.SolicitudCheckout;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.SuscripcionesRepositoryPort;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.SuscripcionesRepositoryPort.EstadoPago;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.InversionistaNoEncontradoException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PagoEnProcesoException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoConfiguradaException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PlanNoEncontradoException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.SuscripcionYaActivaException;
import co.edu.udistrital.accionesud.suscripciones.domain.model.EstadoSuscripcion;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Plan;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Suscripción premium con Stripe (SCRUM-54).
 *
 * <ul>
 *   <li>Pagar crea una suscripción PENDIENTE y la sesión de Stripe Checkout. Nunca se activa aquí:
 *   la activa el aviso firmado de Stripe.</li>
 *   <li>Cada aviso se registra en {@code evento_pago_procesado} en la misma transacción que sus
 *   efectos, y cada pago tiene una referencia única: un aviso repetido no duplica nada.</li>
 *   <li>CANCELADA es terminal: un aviso atrasado no reactiva una suscripción cancelada.</li>
 * </ul>
 */
public class SuscripcionesService implements GestionarSuscripcionUseCase, ProcesarEventoSuscripcionUseCase {

    private static final Logger log = LoggerFactory.getLogger(SuscripcionesService.class);
    static final String ENTIDAD = "SUSCRIPCION";

    private final SuscripcionesRepositoryPort repositorio;
    private final PasarelaSuscripcionesPort pasarela;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;
    private final PublicadorEventosPort eventos;
    private final Clock reloj;

    public SuscripcionesService(SuscripcionesRepositoryPort repositorio, PasarelaSuscripcionesPort pasarela,
                                TransaccionPort transaccion, RegistradorAuditoria auditoria,
                                PublicadorEventosPort eventos, Clock reloj) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.pasarela = Objects.requireNonNull(pasarela);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.eventos = Objects.requireNonNull(eventos);
        this.reloj = Objects.requireNonNull(reloj);
    }

    // ------------------------------------------------------------------ consulta

    @Override
    public List<Plan> planes() {
        return repositorio.planesActivos();
    }

    @Override
    public Optional<Suscripcion> actual(UUID inversionistaId) {
        return repositorio.ultimaDe(inversionistaId);
    }

    // ------------------------------------------------------------------ pago

    @Override
    public CheckoutSuscripcion iniciarPago(UUID inversionistaId, String codigoPlan) {
        Objects.requireNonNull(inversionistaId);
        if (codigoPlan == null || codigoPlan.isBlank()) {
            throw new ValidacionException("planId", "es obligatorio");
        }
        if (!pasarela.configurada()) {
            throw new PasarelaSuscripcionesNoConfiguradaException();
        }
        Plan plan = repositorio.planActivo(codigoPlan.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(PlanNoEncontradoException::new);

        Preparacion preparada = prepararPendiente(inversionistaId, plan);
        Suscripcion pendiente = preparada.suscripcion();
        if (preparada.guardada() && pendiente.sesionPagoId() != null) {
            // Un error transitorio de Stripe al consultar se propaga (502): no se cancela una
            // PENDIENTE que podría estar pagada. Solo una sesión vencida o inexistente se descarta.
            Optional<SesionCheckout> previa = pasarela.consultarSesion(pendiente.sesionPagoId());
            if (previa.isPresent() && previa.get().estado() == EstadoSesion.ABIERTA) {
                return new CheckoutSuscripcion(pendiente, previa.get().url(), previa.get().expiraEn());
            }
            if (previa.isPresent() && previa.get().estado() == EstadoSesion.COMPLETADA) {
                throw new PagoEnProcesoException();
            }
            cancelarPendiente(pendiente.id(), "SESION_DE_PAGO_VENCIDA");
            preparada = prepararPendiente(inversionistaId, plan);
            pendiente = preparada.suscripcion();
        }

        SesionCheckout sesion;
        try {
            sesion = pasarela.crearSesion(new SolicitudCheckout(pendiente.id(), inversionistaId,
                    plan.nombre(), plan.periodo().intervaloStripe(), plan.precio(), plan.moneda()));
        } catch (PasarelaSuscripcionesNoDisponibleException e) {
            // Una nueva todavía no se guardó, así que no queda nada; una ya guardada se termina.
            if (preparada.guardada()) {
                cancelarPendiente(pendiente.id(), "FALLO_PASARELA");
            }
            throw e;
        }
        Suscripcion conSesion = pendiente.conSesion(sesion.id());
        if (!preparada.guardada()) {
            return registrarNueva(conSesion, sesion);
        }
        transaccion.enTransaccion(() -> repositorio.bloquear(conSesion.id())
                .filter(s -> s.estado() == EstadoSuscripcion.PENDIENTE)
                .ifPresent(s -> repositorio.actualizar(s.conSesion(sesion.id()))));
        return new CheckoutSuscripcion(conSesion, sesion.url(), sesion.expiraEn());
    }

    /**
     * @param guardada {@code false} si es una suscripción nueva que solo existe en memoria: se
     *                 guarda (y se audita) después de que Stripe cree la sesión.
     */
    private record Preparacion(Suscripcion suscripcion, boolean guardada) {
    }

    /**
     * La PENDIENTE del mismo plan se retoma; la de otro plan se cancela; con una ACTIVA no se paga.
     * Una suscripción nueva no se guarda aquí: su id (clave de idempotencia en Stripe) se genera en
     * memoria y la fila se crea solo cuando ya existe la sesión de pago.
     */
    private Preparacion prepararPendiente(UUID inversionistaId, Plan plan) {
        String[] sesionAnterior = new String[1];
        Preparacion preparada = transaccion.enTransaccion(() -> {
            if (!repositorio.bloquearInversionista(inversionistaId)) {
                throw new InversionistaNoEncontradoException();
            }
            Optional<Suscripcion> vigente = repositorio.vigenteDe(inversionistaId);
            if (vigente.isPresent()) {
                Suscripcion actual = vigente.get();
                if (actual.estado() == EstadoSuscripcion.ACTIVA) {
                    throw new SuscripcionYaActivaException();
                }
                if (actual.plan().codigo().equals(plan.codigo())) {
                    return new Preparacion(actual, true);
                }
                sesionAnterior[0] = actual.sesionPagoId();
                terminar(actual, "CAMBIO_DE_PLAN");
            }
            return new Preparacion(Suscripcion.pendiente(inversionistaId, plan, reloj.instant()), false);
        });
        expirarSinFallar(sesionAnterior[0]);
        return preparada;
    }

    /** Guarda y audita la suscripción nueva ya con su sesión de pago. */
    private CheckoutSuscripcion registrarNueva(Suscripcion conSesion, SesionCheckout sesion) {
        UUID inversionistaId = conSesion.inversionistaId();
        boolean guardada = transaccion.enTransaccion(() -> {
            if (!repositorio.bloquearInversionista(inversionistaId)) {
                throw new InversionistaNoEncontradoException();
            }
            if (repositorio.vigenteDe(inversionistaId).isPresent()) {
                // Otra solicitud simultánea ya dejó una suscripción vigente.
                return false;
            }
            repositorio.guardar(conSesion);
            auditoria.exitoso(inversionistaId, "SUSCRIPCION_PAGO_INICIADO", ENTIDAD, conSesion.id().toString(),
                    Map.of("plan", conSesion.plan().codigo()));
            return true;
        });
        if (!guardada) {
            expirarSinFallar(sesion.id());
            throw new PagoEnProcesoException();
        }
        return new CheckoutSuscripcion(conSesion, sesion.url(), sesion.expiraEn());
    }

    private void cancelarPendiente(UUID suscripcionId, String motivo) {
        transaccion.enTransaccion(() -> repositorio.bloquear(suscripcionId)
                .filter(s -> s.estado() == EstadoSuscripcion.PENDIENTE)
                .ifPresent(s -> terminar(s, motivo)));
    }

    // ------------------------------------------------------------------ cancelación

    @Override
    public Optional<Suscripcion> cancelar(UUID inversionistaId) {
        Objects.requireNonNull(inversionistaId);
        Optional<Suscripcion> vigente = repositorio.vigenteDe(inversionistaId);
        if (vigente.isEmpty()) {
            return repositorio.ultimaDe(inversionistaId);
        }
        // Primero en Stripe: si falla no se cambia nada y el usuario puede reintentar.
        String enProveedor = vigente.get().proveedorSuscripcionId();
        if (enProveedor != null) {
            pasarela.cancelarSuscripcion(enProveedor);
        }
        String[] sesion = new String[1];
        Optional<Suscripcion> resultado = transaccion.enTransaccion(() -> {
            if (!repositorio.bloquearInversionista(inversionistaId)) {
                throw new InversionistaNoEncontradoException();
            }
            return repositorio.vigenteDe(inversionistaId).map(s -> {
                sesion[0] = s.estado() == EstadoSuscripcion.PENDIENTE ? s.sesionPagoId() : null;
                return terminar(s, "SOLICITUD_DEL_INVERSIONISTA");
            }).or(() -> repositorio.ultimaDe(inversionistaId));
        });
        expirarSinFallar(sesion[0]);
        return resultado;
    }

    private void expirarSinFallar(String sesionId) {
        if (sesionId == null) {
            return;
        }
        try {
            pasarela.expirarSesion(sesionId);
        } catch (RuntimeException e) {
            log.warn("No se pudo cerrar la sesión de pago {}: {}", sesionId, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ avisos de Stripe

    @Override
    public ResultadoEvento procesar(EventoSuscripcion evento) {
        Objects.requireNonNull(evento);
        if (evento.tipo() == EventoSuscripcion.Tipo.IGNORADO) {
            return ResultadoEvento.IGNORADO;
        }
        return transaccion.enTransaccion(() -> {
            if (!repositorio.registrarAviso(evento.proveedor(), evento.eventoId())) {
                return ResultadoEvento.REPETIDO;
            }
            Optional<Suscripcion> encontrada = buscar(evento);
            if (encontrada.isEmpty()) {
                log.warn("Aviso {} ({}) sin suscripción conocida", evento.eventoId(), evento.tipo());
                return ResultadoEvento.SIN_SUSCRIPCION;
            }
            Suscripcion actual = encontrada.get().conProveedor(evento.proveedorSuscripcionId());
            Suscripcion nueva = aplicar(actual, evento);
            if (!nueva.equals(encontrada.get())) {
                repositorio.actualizar(nueva);
            }
            if (nueva.estado() != encontrada.get().estado()) {
                registrarCambio(encontrada.get(), nueva, "AVISO_" + evento.tipo().name(), evento.eventoId());
            }
            return ResultadoEvento.PROCESADO;
        });
    }

    private Optional<Suscripcion> buscar(EventoSuscripcion evento) {
        Optional<Suscripcion> porId = evento.suscripcionId() == null ? Optional.empty()
                : repositorio.bloquear(evento.suscripcionId());
        if (porId.isPresent() || evento.proveedorSuscripcionId() == null) {
            return porId;
        }
        return repositorio.bloquearPorProveedor(evento.proveedorSuscripcionId());
    }

    private Suscripcion aplicar(Suscripcion s, EventoSuscripcion evento) {
        return switch (evento.tipo()) {
            case ACTIVADA, PAGO_APROBADO -> {
                registrarPago(s, evento, EstadoPago.APROBADO,
                        evento.referenciaPago() != null ? evento.referenciaPago() : evento.eventoId());
                yield reactivar(s).conTerminaEn(evento.finPeriodo());
            }
            case PAGO_RECHAZADO -> {
                registrarPago(s, evento, EstadoPago.RECHAZADO, evento.eventoId());
                yield s;
            }
            case ESTADO_ACTUALIZADO -> segunProveedor(s, evento.estadoProveedor()).conTerminaEn(evento.finPeriodo());
            case CANCELADA -> s.estado() == EstadoSuscripcion.CANCELADA ? s : s.terminada(reloj.instant());
            case CHECKOUT_VENCIDO -> s.estado() == EstadoSuscripcion.PENDIENTE
                    && Objects.equals(s.sesionPagoId(), evento.sesionPagoId()) ? s.terminada(reloj.instant()) : s;
            case IGNORADO -> s;
        };
    }

    /** PENDIENTE o VENCIDA pasan a ACTIVA, salvo que el inversionista ya tenga otra vigente. */
    private Suscripcion reactivar(Suscripcion s) {
        return switch (s.estado()) {
            case PENDIENTE -> s.activada(reloj.instant());
            case VENCIDA -> repositorio.vigenteDe(s.inversionistaId()).isPresent() ? s : s.activada(reloj.instant());
            case ACTIVA, CANCELADA -> s;
        };
    }

    private Suscripcion segunProveedor(Suscripcion s, String estado) {
        if (s.estado() == EstadoSuscripcion.CANCELADA || estado == null) {
            return s;
        }
        return switch (estado) {
            case "active", "trialing" -> reactivar(s);
            case "past_due", "unpaid", "paused" ->
                    s.estado() == EstadoSuscripcion.ACTIVA ? s.conEstado(EstadoSuscripcion.VENCIDA) : s;
            case "canceled", "incomplete_expired" -> s.terminada(reloj.instant());
            default -> s;
        };
    }

    private void registrarPago(Suscripcion s, EventoSuscripcion evento, EstadoPago estado, String referencia) {
        if (evento.montoCentavos() < 0) {
            return;
        }
        BigDecimal monto = BigDecimal.valueOf(evento.montoCentavos()).movePointLeft(2);
        String moneda = evento.moneda() == null ? s.plan().moneda() : evento.moneda().toUpperCase(Locale.ROOT);
        boolean nuevo = repositorio.registrarPago(s.id(), monto, moneda, estado, referencia,
                estado == EstadoPago.APROBADO ? reloj.instant() : null);
        if (nuevo) {
            auditoria.exitoso(null, estado == EstadoPago.APROBADO ? "SUSCRIPCION_PAGO_APROBADO"
                            : "SUSCRIPCION_PAGO_RECHAZADO", ENTIDAD, s.id().toString(),
                    Map.of("monto", monto.toPlainString(), "moneda", moneda, "referencia", referencia));
        }
    }

    // ------------------------------------------------------------------ cambios de estado

    private Suscripcion terminar(Suscripcion s, String motivo) {
        Suscripcion cancelada = s.terminada(reloj.instant());
        repositorio.actualizar(cancelada);
        registrarCambio(s, cancelada, motivo, null);
        return cancelada;
    }

    private void registrarCambio(Suscripcion antes, Suscripcion despues, String motivo, String eventoId) {
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("plan", despues.plan().codigo());
        detalle.put("estadoAnterior", antes.estado().name());
        detalle.put("estado", despues.estado().name());
        detalle.put("motivo", motivo);
        if (eventoId != null) {
            detalle.put("eventoProveedor", eventoId);
        }
        // Los avisos de Stripe no tienen actor: el actor es el sistema.
        UUID actor = eventoId == null ? despues.inversionistaId() : null;
        auditoria.exitoso(actor, "SUSCRIPCION_" + despues.estado().name(), ENTIDAD, despues.id().toString(), detalle);
        eventos.publicar(new Eventos.SuscripcionActualizada(auditoria.metadatosEvento(actor),
                despues.inversionistaId(), despues.plan().codigo(), despues.estado().name()));
    }
}
