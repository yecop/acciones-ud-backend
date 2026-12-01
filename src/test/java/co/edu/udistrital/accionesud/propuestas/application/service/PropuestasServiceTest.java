package co.edu.udistrital.accionesud.propuestas.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.propuestas.application.dto.DetallePropuesta;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaOrdenPropuesta;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaPropuesta;
import co.edu.udistrital.accionesud.propuestas.application.port.out.PropuestasRepositoryPort;
import co.edu.udistrital.accionesud.propuestas.domain.exception.ClienteNoAsignadoException;
import co.edu.udistrital.accionesud.propuestas.domain.exception.PropuestaNoEncontradaException;
import co.edu.udistrital.accionesud.propuestas.domain.exception.PropuestaVencidaException;
import co.edu.udistrital.accionesud.propuestas.domain.exception.TransicionPropuestaInvalidaException;
import co.edu.udistrital.accionesud.propuestas.domain.model.EstadoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.EventoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.OrdenPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.Propuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.TipoActor;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.AccesoDenegadoException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Reglas de SCRUM-53 sobre un repositorio en memoria. */
@DisplayName("PropuestasService")
class PropuestasServiceTest {

    private static final Instant INICIO = Instant.parse("2026-11-30T15:00:00Z");

    private final RelojMovil reloj = new RelojMovil(INICIO);
    private PropuestasEnMemoria repositorio;
    private AuditoriaEnMemoriaAdapter auditoria;
    private OrdenesFalsas ordenes;
    private final Set<UUID> comisionistasDeshabilitados = new HashSet<>();
    private PropuestasService servicio;

    private final UUID carlos = UUID.randomUUID();
    private final UUID andrea = UUID.randomUUID();
    private final UUID laura = UUID.randomUUID();
    private final UUID pedro = UUID.randomUUID();
    private UUID asignacionLaura;

    @BeforeEach
    void preparar() {
        repositorio = new PropuestasEnMemoria();
        auditoria = new AuditoriaEnMemoriaAdapter();
        ordenes = new OrdenesFalsas();
        AccesoComisionistaPort acceso = new AccesoComisionistaPort() {
            @Override
            public boolean puedeAcceder(UUID comisionistaId, UUID inversionistaId) {
                return !comisionistasDeshabilitados.contains(comisionistaId)
                        && repositorio.asignacionVigente(comisionistaId, inversionistaId).isPresent();
            }

            @Override
            public Optional<UUID> comisionistaVigenteDe(UUID inversionistaId) {
                return Optional.empty();
            }
        };
        servicio = new PropuestasService(repositorio, ordenes, acceso, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, () -> "trace-propuestas", reloj), reloj);
        asignacionLaura = repositorio.asociar(carlos, laura);
        repositorio.asociar(andrea, pedro);
    }

    // ------------------------------------------------------------------ datos

    private static NuevaOrdenPropuesta compraMarket(String ticker, int cantidad) {
        return new NuevaOrdenPropuesta(ticker, LadoOrden.COMPRA, TipoOrden.MARKET, cantidad, null);
    }

    private NuevaPropuesta nueva(UUID cliente, List<NuevaOrdenPropuesta> ordenesPropuestas) {
        return new NuevaPropuesta(cliente, "Rebalanceo tecnológico", "Subir exposición a tecnología", null,
                ordenesPropuestas, INICIO.plus(Duration.ofDays(2)));
    }

    private DetallePropuesta crearParaLaura() {
        return servicio.crear(carlos, nueva(laura, List.of(compraMarket("AAPL", 3),
                new NuevaOrdenPropuesta("MSFT", LadoOrden.VENTA, TipoOrden.LIMIT, 1, new BigDecimal("410.50")))));
    }

    private List<String> accionesAuditadas() {
        return auditoria.registros().stream().map(RegistroAuditoria::accion).toList();
    }

    private static List<String> camposConError(Runnable accion) {
        try {
            accion.run();
        } catch (ValidacionException e) {
            return e.getErrores().stream().map(ValidacionException.ErrorCampo::campo).toList();
        }
        throw new AssertionError("Se esperaba ValidacionException");
    }

    // ------------------------------------------------------------------ crear

    @Test
    void elComisionistaCreaUnaPropuestaPendienteConHistorialYAuditoria() {
        DetallePropuesta creada = crearParaLaura();

        Propuesta p = creada.propuesta();
        assertThat(p.estado()).isEqualTo(EstadoPropuesta.PENDIENTE_APROBACION);
        assertThat(p.clienteId()).isEqualTo(laura);
        assertThat(p.comisionistaId()).isEqualTo(carlos);
        assertThat(p.ordenes()).extracting(OrdenPropuesta::ticker).containsExactly("AAPL", "MSFT");
        assertThat(p.ordenesCreadas()).isEmpty();
        assertThat(creada.historial()).extracting(EventoPropuesta::estado, EventoPropuesta::actorTipo)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(EstadoPropuesta.PENDIENTE_APROBACION,
                        TipoActor.COMISIONISTA));
        assertThat(accionesAuditadas()).containsExactly("PROPUESTA_CREADA");
    }

    @Test
    void noSeCreaParaUnClienteSinRelacionVigente() {
        assertThatThrownBy(() -> servicio.crear(carlos, nueva(pedro, List.of(compraMarket("AAPL", 1)))))
                .isInstanceOf(ClienteNoAsignadoException.class);
        assertThat(accionesAuditadas()).isEmpty();
    }

    @Test
    void unComisionistaNoHabilitadoNoCreaPropuestas() {
        comisionistasDeshabilitados.add(carlos);

        assertThatThrownBy(this::crearParaLaura).isInstanceOf(AccesoDenegadoException.class);
    }

    @Test
    void validaTituloVencimientoYCadaOrden() {
        NuevaPropuesta invalida = new NuevaPropuesta(laura, "ab", null, null, List.of(
                compraMarket("NOEXISTE", 1),
                new NuevaOrdenPropuesta("AAPL", LadoOrden.COMPRA, TipoOrden.LIMIT, 1, null),
                new NuevaOrdenPropuesta("AAPL", LadoOrden.COMPRA, TipoOrden.MARKET, 1, new BigDecimal("10")),
                new NuevaOrdenPropuesta("AAPL", LadoOrden.VENTA, TipoOrden.STOP_LOSS, 1, null),
                new NuevaOrdenPropuesta("AAPL", null, TipoOrden.MARKET, 0, null)),
                INICIO.minusSeconds(1));

        assertThat(camposConError(() -> servicio.crear(carlos, invalida))).containsExactlyInAnyOrder(
                "titulo", "venceEn", "ordenes[0].ticker", "ordenes[1].precioLimite", "ordenes[2].precioLimite",
                "ordenes[3].tipo", "ordenes[4].lado", "ordenes[4].cantidad");
    }

    @Test
    void limitaLaCantidadDeOrdenesYLaVigencia() {
        List<NuevaOrdenPropuesta> once = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            once.add(compraMarket("AAPL", 1));
        }
        NuevaPropuesta larga = new NuevaPropuesta(laura, "Demasiadas órdenes", null, null, once,
                INICIO.plus(Duration.ofDays(31)));

        assertThat(camposConError(() -> servicio.crear(carlos, larga))).containsExactlyInAnyOrder("ordenes", "venceEn");
        assertThat(camposConError(() -> servicio.crear(carlos, nueva(laura, List.of())))).containsExactly("ordenes");
    }

    @Test
    void laEstrategiaDebeSerDeLaMismaRelacionYEstarActiva() {
        UUID activa = repositorio.agregarEstrategia(asignacionLaura, true);
        UUID archivada = repositorio.agregarEstrategia(asignacionLaura, false);
        UUID ajena = repositorio.agregarEstrategia(UUID.randomUUID(), true);

        NuevaPropuesta base = nueva(laura, List.of(compraMarket("AAPL", 1)));
        assertThat(servicio.crear(carlos, new NuevaPropuesta(laura, base.titulo(), null, activa, base.ordenes(),
                base.venceEn())).propuesta().estrategiaId()).isEqualTo(activa);
        for (UUID invalida : List.of(archivada, ajena)) {
            assertThat(camposConError(() -> servicio.crear(carlos, new NuevaPropuesta(laura, base.titulo(), null,
                    invalida, base.ordenes(), base.venceEn())))).containsExactly("estrategiaId");
        }
    }

    // ------------------------------------------------------------------ aprobar y rechazar

    @Test
    void soloElClienteDeLaPropuestaLaApruebaOLaRechaza() {
        UUID id = crearParaLaura().propuesta().id();

        assertThatThrownBy(() -> servicio.aprobar(pedro, id)).isInstanceOf(PropuestaNoEncontradaException.class);
        assertThatThrownBy(() -> servicio.rechazar(pedro, id, "No me interesa"))
                .isInstanceOf(PropuestaNoEncontradaException.class);
        assertThatThrownBy(() -> servicio.obtenerComoInversionista(pedro, id))
                .isInstanceOf(PropuestaNoEncontradaException.class);
        assertThatThrownBy(() -> servicio.obtenerComoComisionista(andrea, id))
                .isInstanceOf(PropuestaNoEncontradaException.class);

        DetallePropuesta aprobada = servicio.aprobar(laura, id);
        assertThat(aprobada.propuesta().estado()).isEqualTo(EstadoPropuesta.APROBADA);
        assertThat(aprobada.historial()).extracting(EventoPropuesta::actorTipo)
                .containsExactly(TipoActor.COMISIONISTA, TipoActor.INVERSIONISTA);
        assertThat(accionesAuditadas()).containsExactly("PROPUESTA_CREADA", "PROPUESTA_APROBADA");
    }

    @Test
    void rechazarExigeMotivoYLoGuarda() {
        UUID id = crearParaLaura().propuesta().id();

        assertThat(camposConError(() -> servicio.rechazar(laura, id, " "))).containsExactly("motivo");
        DetallePropuesta rechazada = servicio.rechazar(laura, id, "  Prefiero esperar al cierre  ");

        assertThat(rechazada.propuesta().estado()).isEqualTo(EstadoPropuesta.RECHAZADA);
        assertThat(rechazada.propuesta().motivoRechazo()).isEqualTo("Prefiero esperar al cierre");
        assertThat(accionesAuditadas()).containsExactly("PROPUESTA_CREADA", "PROPUESTA_RECHAZADA");
    }

    @Test
    void lasTransicionesInvalidasRespondenConflictoSinCambiarNada() {
        UUID id = crearParaLaura().propuesta().id();

        assertThatThrownBy(() -> servicio.firmar(carlos, id))
                .isInstanceOf(TransicionPropuestaInvalidaException.class);
        servicio.rechazar(laura, id, "No por ahora");
        assertThatThrownBy(() -> servicio.aprobar(laura, id))
                .isInstanceOf(TransicionPropuestaInvalidaException.class);
        assertThatThrownBy(() -> servicio.rechazar(laura, id, "Otra vez"))
                .isInstanceOf(TransicionPropuestaInvalidaException.class);
        assertThatThrownBy(() -> servicio.firmar(carlos, id))
                .isInstanceOf(TransicionPropuestaInvalidaException.class);

        assertThat(repositorio.buscar(id).orElseThrow().estado()).isEqualTo(EstadoPropuesta.RECHAZADA);
        assertThat(ordenes.creadas).isEmpty();
    }

    @Test
    void noSeApruebaSiLaRelacionConElComisionistaTermino() {
        UUID id = crearParaLaura().propuesta().id();
        repositorio.finalizar(asignacionLaura);

        assertThatThrownBy(() -> servicio.aprobar(laura, id))
                .isInstanceOf(TransicionPropuestaInvalidaException.class);
        assertThat(servicio.obtenerComoInversionista(laura, id).propuesta().estado())
                .isEqualTo(EstadoPropuesta.PENDIENTE_APROBACION);
        assertThatThrownBy(() -> servicio.obtenerComoComisionista(carlos, id))
                .isInstanceOf(PropuestaNoEncontradaException.class);
    }

    // ------------------------------------------------------------------ firmar

    @Test
    void firmarCreaLasOrdenesDelClienteUnaSolaVez() {
        UUID id = crearParaLaura().propuesta().id();
        servicio.aprobar(laura, id);

        DetallePropuesta firmada = servicio.firmar(carlos, id);
        DetallePropuesta repetida = servicio.firmar(carlos, id);

        assertThat(firmada.propuesta().estado()).isEqualTo(EstadoPropuesta.FIRMADA);
        assertThat(firmada.propuesta().ordenesCreadas()).hasSize(2);
        assertThat(repetida.propuesta().ordenesCreadas()).isEqualTo(firmada.propuesta().ordenesCreadas());
        assertThat(ordenes.creadas).hasSize(2);
        assertThat(ordenes.creadas).allSatisfy(o -> {
            assertThat(o.inversionista).isEqualTo(laura);
            assertThat(o.comisionista).isEqualTo(carlos);
            assertThat(o.clave).startsWith("propuesta-");
        });
        assertThat(ordenes.creadas.get(1).precioLimite).isEqualByComparingTo("410.50");
        assertThat(accionesAuditadas()).containsExactly("PROPUESTA_CREADA", "PROPUESTA_APROBADA",
                "PROPUESTA_FIRMADA");
    }

    @Test
    void unComisionistaDeshabilitadoNoFirma() {
        UUID id = crearParaLaura().propuesta().id();
        servicio.aprobar(laura, id);
        comisionistasDeshabilitados.add(carlos);

        assertThatThrownBy(() -> servicio.firmar(carlos, id)).isInstanceOf(AccesoDenegadoException.class);
        assertThat(ordenes.creadas).isEmpty();
    }

    // ------------------------------------------------------------------ vencimiento

    @Test
    void unaPropuestaVencidaNoSeApruebaYQuedaMarcadaPorElSistema() {
        UUID id = crearParaLaura().propuesta().id();
        reloj.avanzar(Duration.ofDays(3));

        assertThat(servicio.obtenerComoInversionista(laura, id).propuesta().estado())
                .isEqualTo(EstadoPropuesta.VENCIDA);
        assertThatThrownBy(() -> servicio.aprobar(laura, id)).isInstanceOf(PropuestaVencidaException.class);

        DetallePropuesta vencida = servicio.obtenerComoInversionista(laura, id);
        assertThat(repositorio.buscar(id).orElseThrow().estado()).isEqualTo(EstadoPropuesta.VENCIDA);
        assertThat(vencida.historial()).last().extracting(EventoPropuesta::actorTipo).isEqualTo(TipoActor.SISTEMA);
        assertThat(accionesAuditadas()).containsExactly("PROPUESTA_CREADA", "PROPUESTA_VENCIDA");
        assertThatThrownBy(() -> servicio.aprobar(laura, id)).isInstanceOf(PropuestaVencidaException.class);
    }

    @Test
    void unaAprobadaQueVenceYaNoSeFirma() {
        UUID id = crearParaLaura().propuesta().id();
        servicio.aprobar(laura, id);
        reloj.avanzar(Duration.ofDays(3));

        assertThatThrownBy(() -> servicio.firmar(carlos, id)).isInstanceOf(PropuestaVencidaException.class);
        assertThat(ordenes.creadas).isEmpty();
    }

    @Test
    void elJobVenceSoloLasVigentesConLaFechaCumplida() {
        UUID pendiente = crearParaLaura().propuesta().id();
        UUID firmada = crearParaLaura().propuesta().id();
        servicio.aprobar(laura, firmada);
        servicio.firmar(carlos, firmada);
        UUID lejana = servicio.crear(carlos, new NuevaPropuesta(laura, "Más adelante", null, null,
                List.of(compraMarket("AAPL", 1)), INICIO.plus(Duration.ofDays(20)))).propuesta().id();
        reloj.avanzar(Duration.ofDays(3));

        assertThat(servicio.vencer(10)).isEqualTo(1);
        assertThat(servicio.vencer(10)).isZero();
        assertThat(repositorio.buscar(pendiente).orElseThrow().estado()).isEqualTo(EstadoPropuesta.VENCIDA);
        assertThat(repositorio.buscar(firmada).orElseThrow().estado()).isEqualTo(EstadoPropuesta.FIRMADA);
        assertThat(repositorio.buscar(lejana).orElseThrow().estado()).isEqualTo(EstadoPropuesta.PENDIENTE_APROBACION);
    }

    @Test
    void elListadoMuestraElEstadoEfectivo() {
        crearParaLaura();
        reloj.avanzar(Duration.ofDays(3));

        assertThat(servicio.listarDeInversionista(laura, null, 0, 20).contenido())
                .extracting(Propuesta::estado).containsExactly(EstadoPropuesta.VENCIDA);
        assertThat(servicio.listarDeComisionista(andrea, null, null, 0, 20).contenido()).isEmpty();
    }

    // ------------------------------------------------------------------ dobles

    /** Reloj que la prueba adelanta para simular el paso del tiempo. */
    private static final class RelojMovil extends Clock {
        private Instant ahora;

        RelojMovil(Instant inicio) {
            this.ahora = inicio;
        }

        void avanzar(Duration duracion) {
            ahora = ahora.plus(duracion);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return ahora;
        }
    }

    private static final class OrdenesFalsas implements CrearOrdenUseCase {
        record Creada(UUID id, UUID inversionista, UUID comisionista, String clave, BigDecimal precioLimite) { }

        final List<Creada> creadas = new ArrayList<>();

        @Override
        public OrdenCreada crear(UUID inversionistaId, UUID actorId, String ticker, LadoOrden lado,
                                 UUID comisionistaId, TipoOrden tipo, int cantidad, BigDecimal precioLimite,
                                 BigDecimal precioStop, String claveIdempotencia, boolean tieneComisionista,
                                 boolean confirmarEncolamiento) {
            Optional<Creada> repetida = creadas.stream().filter(c -> c.clave().equals(claveIdempotencia)).findFirst();
            if (repetida.isPresent()) {
                return new OrdenCreada(repetida.get().id(), "PENDIENTE", Instant.EPOCH, true);
            }
            Creada nueva = new Creada(UUID.randomUUID(), inversionistaId, comisionistaId, claveIdempotencia,
                    precioLimite);
            creadas.add(nueva);
            return new OrdenCreada(nueva.id(), "PENDIENTE", Instant.EPOCH, false);
        }
    }

    private static final class PropuestasEnMemoria implements PropuestasRepositoryPort {
        private record Asignacion(UUID comisionista, UUID cliente, boolean vigente) { }

        private record EstrategiaGuardada(UUID asignacion, boolean activa) { }

        private final Map<UUID, Asignacion> asignaciones = new HashMap<>();
        private final Map<UUID, EstrategiaGuardada> estrategias = new HashMap<>();
        private final Map<UUID, Propuesta> propuestas = new LinkedHashMap<>();
        private final Map<UUID, List<EventoPropuesta>> historiales = new HashMap<>();

        UUID asociar(UUID comisionista, UUID cliente) {
            UUID id = UUID.randomUUID();
            asignaciones.put(id, new Asignacion(comisionista, cliente, true));
            return id;
        }

        void finalizar(UUID asignacion) {
            Asignacion a = asignaciones.get(asignacion);
            asignaciones.put(asignacion, new Asignacion(a.comisionista(), a.cliente(), false));
        }

        UUID agregarEstrategia(UUID asignacion, boolean activa) {
            UUID id = UUID.randomUUID();
            estrategias.put(id, new EstrategiaGuardada(asignacion, activa));
            return id;
        }

        @Override
        public Optional<UUID> asignacionVigente(UUID comisionistaId, UUID clienteId) {
            return asignaciones.entrySet().stream()
                    .filter(e -> e.getValue().vigente() && e.getValue().comisionista().equals(comisionistaId)
                            && e.getValue().cliente().equals(clienteId))
                    .map(Map.Entry::getKey).findFirst();
        }

        @Override
        public boolean estrategiaActivaDe(UUID asignacionId, UUID estrategiaId) {
            EstrategiaGuardada e = estrategias.get(estrategiaId);
            return e != null && e.activa() && e.asignacion().equals(asignacionId);
        }

        @Override
        public boolean existeAccion(String ticker) {
            return Set.of("AAPL", "MSFT").contains(ticker);
        }

        @Override
        public void guardar(Propuesta propuesta) {
            propuestas.put(propuesta.id(), propuesta);
        }

        @Override
        public void registrarEvento(UUID propuestaId, EventoPropuesta evento) {
            historiales.computeIfAbsent(propuestaId, k -> new ArrayList<>()).add(evento);
        }

        @Override
        public Optional<Propuesta> buscar(UUID propuestaId) {
            return Optional.ofNullable(propuestas.get(propuestaId)).map(this::conRelacion);
        }

        @Override
        public Optional<Propuesta> bloquear(UUID propuestaId) {
            return buscar(propuestaId);
        }

        @Override
        public void cambiarEstado(UUID propuestaId, EstadoPropuesta estado, String motivoRechazo, Instant en) {
            Propuesta p = propuestas.get(propuestaId);
            propuestas.put(propuestaId, new Propuesta(p.id(), p.asignacionId(), p.relacionVigente(), p.clienteId(),
                    p.clienteNombre(), p.comisionistaId(), p.comisionistaNombre(), p.estrategiaId(),
                    p.estrategiaNombre(), p.titulo(), p.nota(), estado,
                    motivoRechazo == null ? p.motivoRechazo() : motivoRechazo, p.ordenes(), p.creadaEn(),
                    p.venceEn(), en));
        }

        @Override
        public void asignarOrden(UUID itemId, UUID ordenId) {
            propuestas.replaceAll((id, p) -> new Propuesta(p.id(), p.asignacionId(), p.relacionVigente(),
                    p.clienteId(), p.clienteNombre(), p.comisionistaId(), p.comisionistaNombre(), p.estrategiaId(),
                    p.estrategiaNombre(), p.titulo(), p.nota(), p.estado(), p.motivoRechazo(),
                    p.ordenes().stream().map(o -> o.id().equals(itemId)
                            ? new OrdenPropuesta(o.id(), o.posicion(), o.ticker(), o.lado(), o.tipo(), o.cantidad(),
                                    o.precioLimite(), ordenId)
                            : o).toList(),
                    p.creadaEn(), p.venceEn(), p.actualizadaEn()));
        }

        @Override
        public List<EventoPropuesta> historial(UUID propuestaId) {
            return List.copyOf(historiales.getOrDefault(propuestaId, List.of()));
        }

        @Override
        public Pagina<Propuesta> deInversionista(UUID inversionistaId, EstadoPropuesta estado, Instant ahora,
                                                 int pagina, int tamano) {
            return pagina(p -> p.clienteId().equals(inversionistaId), estado, ahora, pagina, tamano);
        }

        @Override
        public Pagina<Propuesta> deComisionista(UUID comisionistaId, UUID clienteId, EstadoPropuesta estado,
                                                Instant ahora, int pagina, int tamano) {
            return pagina(p -> p.comisionistaId().equals(comisionistaId) && p.relacionVigente()
                    && (clienteId == null || p.clienteId().equals(clienteId)), estado, ahora, pagina, tamano);
        }

        @Override
        public List<UUID> bloquearVencidas(Instant ahora, int limite) {
            return propuestas.values().stream().filter(p -> p.vencidaEn(ahora)).limit(limite)
                    .map(Propuesta::id).toList();
        }

        private Pagina<Propuesta> pagina(Predicate<Propuesta> filtro, EstadoPropuesta estado, Instant ahora,
                                         int pagina, int tamano) {
            List<Propuesta> todas = propuestas.values().stream().map(this::conRelacion).filter(filtro)
                    .filter(p -> estado == null || p.estadoEn(ahora) == estado)
                    .sorted(Comparator.comparing(Propuesta::creadaEn).reversed()).toList();
            return Pagina.de(todas.stream().skip((long) pagina * tamano).limit(tamano).toList(), pagina, tamano,
                    todas.size());
        }

        private Propuesta conRelacion(Propuesta p) {
            boolean vigente = asignaciones.get(p.asignacionId()).vigente();
            return new Propuesta(p.id(), p.asignacionId(), vigente, p.clienteId(), p.clienteNombre(),
                    p.comisionistaId(), p.comisionistaNombre(), p.estrategiaId(), p.estrategiaNombre(), p.titulo(),
                    p.nota(), p.estado(), p.motivoRechazo(), p.ordenes(), p.creadaEn(), p.venceEn(),
                    p.actualizadaEn());
        }
    }
}
