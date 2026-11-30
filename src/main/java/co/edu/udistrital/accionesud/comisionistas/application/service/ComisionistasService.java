package co.edu.udistrital.accionesud.comisionistas.application.service;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.comisionistas.application.port.in.ConsultarClientesUseCase;
import co.edu.udistrital.accionesud.comisionistas.application.port.in.GestionarAsociacionUseCase;
import co.edu.udistrital.accionesud.comisionistas.application.port.in.GestionarEstrategiasUseCase;
import co.edu.udistrital.accionesud.comisionistas.application.port.out.ComisionistasRepositoryPort;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.ClienteNoEncontradoException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.ComisionistaNoEncontradoException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.ComisionistaNoHabilitadoException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaNoEncontradaException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.InversionistaNoEncontradoException;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Asociacion;
import co.edu.udistrital.accionesud.comisionistas.domain.model.AsociacionVigente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Cliente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.AccesoDenegadoException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Asociación inversionista–comisionista, clientes y estrategias (SCRUM-52).
 *
 * <p>Cada cambio de asociación se escribe, audita y publica en una sola transacción: un cambio
 * de comisionista finaliza la relación anterior y crea la nueva, o no hace ninguna de las dos.</p>
 */
public class ComisionistasService
        implements GestionarAsociacionUseCase, ConsultarClientesUseCase, GestionarEstrategiasUseCase {

    static final String ENTIDAD_ASOCIACION = "ASIGNACION_COMISIONISTA";
    static final String ENTIDAD_ESTRATEGIA = "ESTRATEGIA_CLIENTE";
    static final String ASIGNADA = "ASIGNADA";
    static final String FINALIZADA = "FINALIZADA";

    private final ComisionistasRepositoryPort repositorio;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;
    private final PublicadorEventosPort eventos;
    private final Clock reloj;

    public ComisionistasService(ComisionistasRepositoryPort repositorio, TransaccionPort transaccion,
                                RegistradorAuditoria auditoria, PublicadorEventosPort eventos, Clock reloj) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.eventos = Objects.requireNonNull(eventos);
        this.reloj = Objects.requireNonNull(reloj);
    }

    // ------------------------------------------------------------------ asociación

    @Override
    public List<Comisionista> listarDisponibles() {
        LocalDate hoy = LocalDate.now(reloj);
        return repositorio.listarComisionistas().stream().filter(c -> c.habilitadoEn(hoy)).toList();
    }

    @Override
    public Optional<AsociacionVigente> consultar(UUID inversionistaId) {
        return repositorio.asociacionVigente(inversionistaId).map(this::conComisionista);
    }

    @Override
    public AsociacionVigente asociar(UUID inversionistaId, UUID comisionistaId) {
        Objects.requireNonNull(inversionistaId);
        if (comisionistaId == null) {
            throw new ValidacionException("comisionistaId", "es obligatorio");
        }
        return transaccion.enTransaccion(() -> {
            if (!repositorio.bloquearInversionista(inversionistaId)) {
                throw new InversionistaNoEncontradoException();
            }
            Comisionista comisionista = repositorio.buscarComisionista(comisionistaId)
                    .orElseThrow(ComisionistaNoEncontradoException::new);
            Optional<Asociacion> anterior = repositorio.asociacionVigente(inversionistaId);
            // Repetir la asociación vigente no cambia nada, así que no se vuelve a exigir la
            // habilitación: el PUT es idempotente aunque la certificación haya vencido después.
            if (anterior.isPresent() && anterior.get().comisionistaId().equals(comisionistaId)) {
                return new AsociacionVigente(anterior.get(), comisionista);
            }
            if (!comisionista.habilitadoEn(LocalDate.now(reloj))) {
                throw new ComisionistaNoHabilitadoException();
            }
            Instant ahora = reloj.instant();
            anterior.ifPresent(a -> terminar(a, inversionistaId, ahora, "CAMBIO_DE_COMISIONISTA"));

            Asociacion nueva = Asociacion.nueva(inversionistaId, comisionistaId, ahora);
            repositorio.guardarAsociacion(nueva);
            Map<String, String> detalle = detalle(nueva);
            anterior.ifPresent(a -> detalle.put("comisionistaAnteriorId", a.comisionistaId().toString()));
            auditoria.exitoso(inversionistaId, "ASOCIACION_COMISIONISTA_ASIGNADA", ENTIDAD_ASOCIACION,
                    nueva.id().toString(), detalle);
            eventos.publicar(new Eventos.AsociacionComisionistaCambiada(
                    auditoria.metadatosEvento(inversionistaId), inversionistaId, comisionistaId, ASIGNADA));
            return new AsociacionVigente(nueva, comisionista);
        });
    }

    @Override
    public boolean finalizar(UUID inversionistaId) {
        Objects.requireNonNull(inversionistaId);
        return transaccion.enTransaccion(() -> {
            if (!repositorio.bloquearInversionista(inversionistaId)) {
                throw new InversionistaNoEncontradoException();
            }
            Optional<Asociacion> vigente = repositorio.asociacionVigente(inversionistaId);
            vigente.ifPresent(a -> terminar(a, inversionistaId, reloj.instant(), "SOLICITUD_DEL_INVERSIONISTA"));
            return vigente.isPresent();
        });
    }

    private void terminar(Asociacion asociacion, UUID actorId, Instant ahora, String motivo) {
        repositorio.finalizarAsociacion(asociacion.id(), ahora);
        Map<String, String> detalle = detalle(asociacion);
        detalle.put("motivo", motivo);
        auditoria.exitoso(actorId, "ASOCIACION_COMISIONISTA_FINALIZADA", ENTIDAD_ASOCIACION,
                asociacion.id().toString(), detalle);
        eventos.publicar(new Eventos.AsociacionComisionistaCambiada(auditoria.metadatosEvento(actorId),
                asociacion.inversionistaId(), asociacion.comisionistaId(), FINALIZADA));
    }

    private AsociacionVigente conComisionista(Asociacion asociacion) {
        Comisionista comisionista = repositorio.buscarComisionista(asociacion.comisionistaId())
                .orElseThrow(ComisionistaNoEncontradoException::new);
        return new AsociacionVigente(asociacion, comisionista);
    }

    private static Map<String, String> detalle(Asociacion asociacion) {
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("inversionistaId", asociacion.inversionistaId().toString());
        detalle.put("comisionistaId", asociacion.comisionistaId().toString());
        return detalle;
    }

    // ------------------------------------------------------------------ clientes

    @Override
    public Pagina<Cliente> listarClientes(UUID comisionistaId, int pagina, int tamano) {
        Pagina.validar(pagina, tamano);
        exigirHabilitado(comisionistaId);
        return repositorio.clientesDe(comisionistaId, pagina, tamano);
    }

    @Override
    public Cliente obtenerCliente(UUID comisionistaId, UUID clienteId) {
        exigirHabilitado(comisionistaId);
        return repositorio.clienteDe(comisionistaId, clienteId).orElseThrow(ClienteNoEncontradoException::new);
    }

    /**
     * Un comisionista inactivo, con el usuario suspendido o con la certificación vencida no ve ni
     * modifica clientes ni estrategias (mismo criterio que {@code AccesoComisionistaPort}).
     */
    private void exigirHabilitado(UUID comisionistaId) {
        boolean habilitado = comisionistaId != null && repositorio.buscarComisionista(comisionistaId)
                .map(c -> c.habilitadoEn(LocalDate.now(reloj)))
                .orElse(false);
        if (!habilitado) {
            throw new AccesoDenegadoException("El comisionista no está activo o su certificación no está vigente");
        }
    }

    // ------------------------------------------------------------------ estrategias

    @Override
    public Pagina<Estrategia> listar(UUID comisionistaId, UUID clienteId, EstadoEstrategia estado,
                                     int pagina, int tamano) {
        Pagina.validar(pagina, tamano);
        exigirHabilitado(comisionistaId);
        return repositorio.estrategiasDe(comisionistaId, clienteId, estado, pagina, tamano);
    }

    @Override
    public Estrategia crear(UUID comisionistaId, UUID clienteId, String nombre, String descripcion) {
        if (clienteId == null) {
            throw new ValidacionException("clienteId", "es obligatorio");
        }
        exigirHabilitado(comisionistaId);
        return transaccion.enTransaccion(() -> {
            Asociacion asociacion = repositorio.asociacionVigente(clienteId)
                    .filter(a -> a.comisionistaId().equals(comisionistaId))
                    .orElseThrow(ClienteNoEncontradoException::new);
            Estrategia estrategia = new Estrategia(UUID.randomUUID(), asociacion.id(), clienteId, nombre,
                    descripcion, EstadoEstrategia.ACTIVA, reloj.instant());
            repositorio.guardarEstrategia(estrategia);
            auditoria.exitoso(comisionistaId, "ESTRATEGIA_CREADA", ENTIDAD_ESTRATEGIA, estrategia.id().toString(),
                    Map.of("clienteId", clienteId.toString(), "nombre", estrategia.nombre()));
            return estrategia;
        });
    }

    @Override
    public Estrategia actualizar(UUID comisionistaId, UUID estrategiaId, String nombre, String descripcion,
                                 EstadoEstrategia estado) {
        exigirHabilitado(comisionistaId);
        return transaccion.enTransaccion(() -> {
            Estrategia actual = repositorio.estrategiaDe(comisionistaId, estrategiaId)
                    .orElseThrow(EstrategiaNoEncontradaException::new);
            Estrategia nueva = actual.conCambios(nombre, descripcion, estado);
            if (nueva.equals(actual)) {
                return actual;
            }
            repositorio.actualizarEstrategia(nueva);
            Map<String, String> detalle = new LinkedHashMap<>();
            detalle.put("clienteId", nueva.clienteId().toString());
            detalle.put("nombre", nueva.nombre());
            detalle.put("estado", nueva.estado().name());
            auditoria.exitoso(comisionistaId, "ESTRATEGIA_ACTUALIZADA", ENTIDAD_ESTRATEGIA,
                    nueva.id().toString(), detalle);
            return nueva;
        });
    }
}
