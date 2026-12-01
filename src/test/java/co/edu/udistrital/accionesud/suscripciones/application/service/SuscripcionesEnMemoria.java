package co.edu.udistrital.accionesud.suscripciones.application.service;

import co.edu.udistrital.accionesud.suscripciones.application.port.out.PasarelaSuscripcionesPort;
import co.edu.udistrital.accionesud.suscripciones.application.port.out.SuscripcionesRepositoryPort;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Plan;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Repositorio y pasarela en memoria para probar las reglas sin base de datos ni Stripe. */
class SuscripcionesEnMemoria implements SuscripcionesRepositoryPort, PasarelaSuscripcionesPort {

    static final Plan MENSUAL = new Plan((short) 1, "MENSUAL", "Suscripción mensual", Plan.Periodo.MENSUAL,
            new BigDecimal("12.00"), "USD");
    static final Plan ANUAL = new Plan((short) 2, "ANUAL", "Suscripción anual", Plan.Periodo.ANUAL,
            new BigDecimal("120.00"), "USD");

    record Pago(UUID suscripcionId, BigDecimal monto, EstadoPago estado, String referencia) { }

    final Set<UUID> inversionistas = new HashSet<>();
    final Map<UUID, Suscripcion> suscripciones = new LinkedHashMap<>();
    final Set<String> avisos = new HashSet<>();
    final List<Pago> pagos = new ArrayList<>();

    // pasarela
    boolean configurada = true;
    final Map<String, EstadoSesion> sesiones = new LinkedHashMap<>();
    final List<SolicitudCheckout> sesionesCreadas = new ArrayList<>();
    final List<String> canceladasEnStripe = new ArrayList<>();
    final List<String> expiradas = new ArrayList<>();
    RuntimeException fallaAlCancelar;
    RuntimeException fallaAlCrear;
    RuntimeException fallaAlConsultar;

    // ------------------------------------------------------------------ repositorio

    @Override
    public List<Plan> planesActivos() {
        return List.of(MENSUAL, ANUAL);
    }

    @Override
    public Optional<Plan> planActivo(String codigo) {
        return planesActivos().stream().filter(p -> p.codigo().equals(codigo)).findFirst();
    }

    @Override
    public boolean bloquearInversionista(UUID inversionistaId) {
        return inversionistas.contains(inversionistaId);
    }

    @Override
    public Optional<Suscripcion> vigenteDe(UUID inversionistaId) {
        return suscripciones.values().stream()
                .filter(s -> s.inversionistaId().equals(inversionistaId) && s.estado().vigente()).findFirst();
    }

    @Override
    public Optional<Suscripcion> ultimaDe(UUID inversionistaId) {
        return suscripciones.values().stream().filter(s -> s.inversionistaId().equals(inversionistaId))
                .max(Comparator.comparing(Suscripcion::creadaEn).thenComparing(s -> List.copyOf(suscripciones.keySet())
                        .indexOf(s.id())));
    }

    @Override
    public Optional<Suscripcion> bloquear(UUID suscripcionId) {
        return Optional.ofNullable(suscripciones.get(suscripcionId));
    }

    @Override
    public Optional<Suscripcion> bloquearPorProveedor(String proveedorSuscripcionId) {
        return suscripciones.values().stream()
                .filter(s -> proveedorSuscripcionId.equals(s.proveedorSuscripcionId())).findFirst();
    }

    @Override
    public void guardar(Suscripcion s) {
        if (s.estado().vigente() && vigenteDe(s.inversionistaId()).isPresent()) {
            throw new IllegalStateException("uq_suscripcion_activa_inversionista");
        }
        suscripciones.put(s.id(), s);
    }

    @Override
    public void actualizar(Suscripcion s) {
        suscripciones.put(s.id(), s);
    }

    @Override
    public boolean registrarAviso(String proveedor, String eventoId) {
        return avisos.add(proveedor + ":" + eventoId);
    }

    @Override
    public boolean registrarPago(UUID suscripcionId, BigDecimal monto, String moneda, EstadoPago estado,
                                 String referencia, Instant pagadoEn) {
        if (pagos.stream().anyMatch(p -> p.referencia().equals(referencia))) {
            return false;
        }
        pagos.add(new Pago(suscripcionId, monto, estado, referencia));
        return true;
    }

    // ------------------------------------------------------------------ pasarela

    @Override
    public boolean configurada() {
        return configurada;
    }

    @Override
    public SesionCheckout crearSesion(SolicitudCheckout solicitud) {
        if (fallaAlCrear != null) {
            throw fallaAlCrear;
        }
        sesionesCreadas.add(solicitud);
        String id = "cs_" + solicitud.suscripcionId();
        sesiones.putIfAbsent(id, EstadoSesion.ABIERTA);
        return new SesionCheckout(id, "https://checkout.stripe.test/" + id, Instant.parse("2026-11-30T15:00:00Z"),
                sesiones.get(id));
    }

    @Override
    public Optional<SesionCheckout> consultarSesion(String sesionId) {
        if (fallaAlConsultar != null) {
            throw fallaAlConsultar;
        }
        return Optional.ofNullable(sesiones.get(sesionId)).map(estado -> new SesionCheckout(sesionId,
                estado == EstadoSesion.ABIERTA ? "https://checkout.stripe.test/" + sesionId : null, null, estado));
    }

    @Override
    public void expirarSesion(String sesionId) {
        expiradas.add(sesionId);
        sesiones.put(sesionId, EstadoSesion.VENCIDA);
    }

    @Override
    public void cancelarSuscripcion(String proveedorSuscripcionId) {
        if (fallaAlCancelar != null) {
            throw fallaAlCancelar;
        }
        canceladasEnStripe.add(proveedorSuscripcionId);
    }
}
