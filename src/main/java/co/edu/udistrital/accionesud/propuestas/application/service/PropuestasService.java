package co.edu.udistrital.accionesud.propuestas.application.service;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.domain.service.ValidadorPrecioOrden;
import co.edu.udistrital.accionesud.propuestas.application.dto.DetallePropuesta;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaOrdenPropuesta;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaPropuesta;
import co.edu.udistrital.accionesud.propuestas.application.port.in.GestionarPropuestasUseCase;
import co.edu.udistrital.accionesud.propuestas.application.port.in.VencerPropuestasUseCase;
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
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException.ErrorCampo;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Propuestas de órdenes (SCRUM-53).
 *
 * <p>Cada transición bloquea la fila de la propuesta, así que dos acciones a la vez sobre la misma
 * propuesta se aplican una detrás de otra. El cambio de estado, su historial y su auditoría se
 * escriben en la misma transacción. Al firmar, las órdenes se crean con una clave idempotente por
 * orden de la propuesta; si alguna falla (fondos, mercado, proveedor) no se crea ninguna y la
 * propuesta sigue APROBADA.</p>
 */
public class PropuestasService implements GestionarPropuestasUseCase, VencerPropuestasUseCase {

    static final String ENTIDAD = "PROPUESTA_ORDEN";
    static final int TITULO_MIN = 3;
    static final int TITULO_MAX = 80;
    static final int NOTA_MAX = 500;
    static final int MOTIVO_MIN = 3;
    static final int MOTIVO_MAX = 300;
    static final int MAX_ORDENES = 10;
    static final int MAX_CANTIDAD = 1_000_000;
    static final Duration MAX_VIGENCIA = Duration.ofDays(30);

    private final PropuestasRepositoryPort repositorio;
    private final CrearOrdenUseCase crearOrden;
    private final AccesoComisionistaPort acceso;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;
    private final Clock reloj;

    public PropuestasService(PropuestasRepositoryPort repositorio, CrearOrdenUseCase crearOrden,
                             AccesoComisionistaPort acceso, TransaccionPort transaccion,
                             RegistradorAuditoria auditoria, Clock reloj) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.crearOrden = Objects.requireNonNull(crearOrden);
        this.acceso = Objects.requireNonNull(acceso);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.reloj = Objects.requireNonNull(reloj);
    }

    // ------------------------------------------------------------------ consultas

    @Override
    public Pagina<Propuesta> listarDeInversionista(UUID inversionistaId, EstadoPropuesta estado, int pagina,
                                                   int tamano) {
        Pagina.validar(pagina, tamano);
        Instant ahora = reloj.instant();
        return repositorio.deInversionista(inversionistaId, estado, ahora, pagina, tamano)
                .mapear(p -> efectiva(p, ahora));
    }

    @Override
    public Pagina<Propuesta> listarDeComisionista(UUID comisionistaId, UUID clienteId, EstadoPropuesta estado,
                                                  int pagina, int tamano) {
        Pagina.validar(pagina, tamano);
        Instant ahora = reloj.instant();
        return repositorio.deComisionista(comisionistaId, clienteId, estado, ahora, pagina, tamano)
                .mapear(p -> efectiva(p, ahora));
    }

    @Override
    public DetallePropuesta obtenerComoInversionista(UUID inversionistaId, UUID propuestaId) {
        return repositorio.buscar(propuestaId).filter(delInversionista(inversionistaId))
                .map(p -> detalle(p, reloj.instant()))
                .orElseThrow(PropuestaNoEncontradaException::new);
    }

    @Override
    public DetallePropuesta obtenerComoComisionista(UUID comisionistaId, UUID propuestaId) {
        return repositorio.buscar(propuestaId).filter(delComisionista(comisionistaId))
                .map(p -> detalle(p, reloj.instant()))
                .orElseThrow(PropuestaNoEncontradaException::new);
    }

    // ------------------------------------------------------------------ crear

    @Override
    public DetallePropuesta crear(UUID comisionistaId, NuevaPropuesta solicitud) {
        Objects.requireNonNull(comisionistaId);
        if (solicitud == null || solicitud.clienteId() == null) {
            throw new ValidacionException("clienteId", "es obligatorio");
        }
        UUID asignacionId = repositorio.asignacionVigente(comisionistaId, solicitud.clienteId())
                .orElseThrow(ClienteNoAsignadoException::new);
        acceso.exigirAcceso(comisionistaId, solicitud.clienteId());

        Instant ahora = reloj.instant();
        List<ErrorCampo> errores = new ArrayList<>();
        String titulo = texto(solicitud.titulo());
        if (titulo == null || titulo.length() < TITULO_MIN || titulo.length() > TITULO_MAX) {
            errores.add(new ErrorCampo("titulo", "debe tener entre " + TITULO_MIN + " y " + TITULO_MAX
                    + " caracteres"));
        }
        String nota = texto(solicitud.nota());
        if (nota != null && nota.length() > NOTA_MAX) {
            errores.add(new ErrorCampo("nota", "no puede superar " + NOTA_MAX + " caracteres"));
        }
        if (solicitud.venceEn() == null || !solicitud.venceEn().isAfter(ahora)) {
            errores.add(new ErrorCampo("venceEn", "debe ser una fecha futura"));
        } else if (solicitud.venceEn().isAfter(ahora.plus(MAX_VIGENCIA))) {
            errores.add(new ErrorCampo("venceEn", "no puede superar " + MAX_VIGENCIA.toDays() + " días"));
        }
        if (solicitud.estrategiaId() != null
                && !repositorio.estrategiaActivaDe(asignacionId, solicitud.estrategiaId())) {
            errores.add(new ErrorCampo("estrategiaId", "no existe, está archivada o es de otro cliente"));
        }
        List<OrdenPropuesta> ordenes = ordenes(solicitud.ordenes(), errores);
        if (!errores.isEmpty()) {
            throw new ValidacionException(errores);
        }

        Propuesta propuesta = new Propuesta(UUID.randomUUID(), asignacionId, true, solicitud.clienteId(), null,
                comisionistaId, null, solicitud.estrategiaId(), null, titulo, nota,
                EstadoPropuesta.PENDIENTE_APROBACION, null, ordenes, ahora, solicitud.venceEn(), ahora);
        return transaccion.enTransaccion(() -> {
            repositorio.guardar(propuesta);
            repositorio.registrarEvento(propuesta.id(), new EventoPropuesta(EstadoPropuesta.PENDIENTE_APROBACION,
                    ahora, TipoActor.COMISIONISTA, comisionistaId, "Propuesta creada"));
            Map<String, String> datos = datosAuditoria(propuesta);
            datos.put("venceEn", propuesta.venceEn().toString());
            auditoria.exitoso(comisionistaId, "PROPUESTA_CREADA", ENTIDAD, propuesta.id().toString(), datos);
            return detalleActual(propuesta.id(), ahora);
        });
    }

    private List<OrdenPropuesta> ordenes(List<NuevaOrdenPropuesta> solicitadas, List<ErrorCampo> errores) {
        if (solicitadas == null || solicitadas.isEmpty()) {
            errores.add(new ErrorCampo("ordenes", "agrega al menos una orden"));
            return List.of();
        }
        if (solicitadas.size() > MAX_ORDENES) {
            errores.add(new ErrorCampo("ordenes", "máximo " + MAX_ORDENES + " órdenes"));
            return List.of();
        }
        List<OrdenPropuesta> ordenes = new ArrayList<>();
        for (int i = 0; i < solicitadas.size(); i++) {
            String campo = "ordenes[" + i + "].";
            NuevaOrdenPropuesta o = solicitadas.get(i);
            if (o == null) {
                errores.add(new ErrorCampo("ordenes[" + i + "]", "es obligatoria"));
                continue;
            }
            int antes = errores.size();
            String ticker = texto(o.ticker());
            ticker = ticker == null ? null : ticker.toUpperCase(Locale.ROOT);
            if (ticker == null) {
                errores.add(new ErrorCampo(campo + "ticker", "es obligatorio"));
            } else if (!repositorio.existeAccion(ticker)) {
                errores.add(new ErrorCampo(campo + "ticker", "no está en el catálogo de acciones"));
            }
            if (o.lado() == null) {
                errores.add(new ErrorCampo(campo + "lado", "es obligatorio (COMPRA o VENTA)"));
            }
            if (o.tipo() != TipoOrden.MARKET && o.tipo() != TipoOrden.LIMIT) {
                errores.add(new ErrorCampo(campo + "tipo", "solo MARKET y LIMIT están permitidos"));
            } else if (o.tipo() == TipoOrden.MARKET && o.precioLimite() != null) {
                errores.add(new ErrorCampo(campo + "precioLimite", "solo aplica a órdenes LIMIT"));
            } else {
                try {
                    ValidadorPrecioOrden.validar(o.tipo(), o.precioLimite(), null);
                } catch (ValidacionException e) {
                    e.getErrores().forEach(err -> errores.add(new ErrorCampo(campo + err.campo(), err.mensaje())));
                }
            }
            if (o.cantidad() == null || o.cantidad() < 1 || o.cantidad() > MAX_CANTIDAD) {
                errores.add(new ErrorCampo(campo + "cantidad", "debe estar entre 1 y " + MAX_CANTIDAD));
            }
            if (errores.size() == antes) {
                ordenes.add(new OrdenPropuesta(UUID.randomUUID(), i, ticker, o.lado(), o.tipo(), o.cantidad(),
                        o.precioLimite(), null));
            }
        }
        return ordenes;
    }

    // ------------------------------------------------------------------ transiciones

    @Override
    public DetallePropuesta aprobar(UUID inversionistaId, UUID propuestaId) {
        Instant ahora = reloj.instant();
        return transicion(propuestaId, delInversionista(inversionistaId), ahora, p -> {
            exigirEstado(p, EstadoPropuesta.PENDIENTE_APROBACION);
            if (!p.relacionVigente()) {
                throw new TransicionPropuestaInvalidaException(
                        "La relación con el comisionista terminó; la propuesta ya no se puede aprobar");
            }
            cambiar(p, EstadoPropuesta.APROBADA, null, ahora, TipoActor.INVERSIONISTA, inversionistaId,
                    "Aprobada por el cliente");
            auditoria.exitoso(inversionistaId, "PROPUESTA_APROBADA", ENTIDAD, p.id().toString(), datosAuditoria(p));
        });
    }

    @Override
    public DetallePropuesta rechazar(UUID inversionistaId, UUID propuestaId, String motivo) {
        String texto = texto(motivo);
        if (texto == null || texto.length() < MOTIVO_MIN || texto.length() > MOTIVO_MAX) {
            throw new ValidacionException("motivo", "debe tener entre " + MOTIVO_MIN + " y " + MOTIVO_MAX
                    + " caracteres");
        }
        Instant ahora = reloj.instant();
        return transicion(propuestaId, delInversionista(inversionistaId), ahora, p -> {
            exigirEstado(p, EstadoPropuesta.PENDIENTE_APROBACION);
            cambiar(p, EstadoPropuesta.RECHAZADA, texto, ahora, TipoActor.INVERSIONISTA, inversionistaId, texto);
            Map<String, String> datos = datosAuditoria(p);
            datos.put("motivo", texto);
            auditoria.exitoso(inversionistaId, "PROPUESTA_RECHAZADA", ENTIDAD, p.id().toString(), datos);
        });
    }

    @Override
    public DetallePropuesta firmar(UUID comisionistaId, UUID propuestaId) {
        Instant ahora = reloj.instant();
        return transicion(propuestaId, delComisionista(comisionistaId), ahora, p -> {
            acceso.exigirAcceso(comisionistaId, p.clienteId());
            if (p.estado() == EstadoPropuesta.FIRMADA) {
                return; // Firma repetida: ya se procesó, no se crea nada más.
            }
            exigirEstado(p, EstadoPropuesta.APROBADA);
            List<String> ordenesIds = new ArrayList<>();
            for (OrdenPropuesta o : p.ordenes()) {
                OrdenCreada creada = crearOrden.crear(p.clienteId(), comisionistaId, o.ticker(), o.lado(),
                        comisionistaId, o.tipo(), o.cantidad(), o.precioLimite(), null, o.claveIdempotencia(),
                        true, true);
                repositorio.asignarOrden(o.id(), creada.id());
                ordenesIds.add(creada.id().toString());
            }
            cambiar(p, EstadoPropuesta.FIRMADA, null, ahora, TipoActor.COMISIONISTA, comisionistaId,
                    "Firmada por el comisionista");
            Map<String, String> datos = datosAuditoria(p);
            datos.put("ordenesIds", String.join(",", ordenesIds));
            auditoria.exitoso(comisionistaId, "PROPUESTA_FIRMADA", ENTIDAD, p.id().toString(), datos);
        });
    }

    @Override
    public int vencer(int maximo) {
        Instant ahora = reloj.instant();
        return transaccion.enTransaccion(() -> {
            List<UUID> vencidas = repositorio.bloquearVencidas(ahora, maximo);
            vencidas.forEach(id -> repositorio.buscar(id).ifPresent(p -> marcarVencida(p, ahora)));
            return vencidas.size();
        });
    }

    /**
     * Bloquea la propuesta y aplica la acción. Si ya venció, la marca VENCIDA (eso sí se guarda) y
     * después responde 409 PROPUESTA_VENCIDA.
     */
    private DetallePropuesta transicion(UUID propuestaId, Predicate<Propuesta> visible, Instant ahora,
                                        java.util.function.Consumer<Propuesta> accion) {
        DetallePropuesta resultado = transaccion.enTransaccion(() -> {
            Propuesta p = repositorio.bloquear(propuestaId).filter(visible)
                    .orElseThrow(PropuestaNoEncontradaException::new);
            if (p.vencidaEn(ahora)) {
                marcarVencida(p, ahora);
                return null;
            }
            accion.accept(p);
            return detalleActual(propuestaId, ahora);
        });
        if (resultado == null) {
            throw new PropuestaVencidaException();
        }
        return resultado;
    }

    private static void exigirEstado(Propuesta p, EstadoPropuesta esperado) {
        if (p.estado() == EstadoPropuesta.VENCIDA) {
            throw new PropuestaVencidaException();
        }
        if (p.estado() != esperado) {
            throw new TransicionPropuestaInvalidaException(
                    "La propuesta está en estado " + p.estado() + " y no permite esta acción");
        }
    }

    private void marcarVencida(Propuesta p, Instant ahora) {
        cambiar(p, EstadoPropuesta.VENCIDA, null, ahora, TipoActor.SISTEMA, null, "Venció sin respuesta");
        Map<String, String> datos = datosAuditoria(p);
        datos.put("estadoAnterior", p.estado().name());
        auditoria.exitoso(null, "PROPUESTA_VENCIDA", ENTIDAD, p.id().toString(), datos);
    }

    private void cambiar(Propuesta p, EstadoPropuesta nuevo, String motivoRechazo, Instant ahora, TipoActor actor,
                         UUID actorId, String motivo) {
        repositorio.cambiarEstado(p.id(), nuevo, motivoRechazo, ahora);
        repositorio.registrarEvento(p.id(), new EventoPropuesta(nuevo, ahora, actor, actorId, motivo));
    }

    // ------------------------------------------------------------------ apoyo

    private static Predicate<Propuesta> delInversionista(UUID inversionistaId) {
        return p -> p.clienteId().equals(inversionistaId);
    }

    /** El comisionista solo ve las propuestas de sus relaciones vigentes. */
    private static Predicate<Propuesta> delComisionista(UUID comisionistaId) {
        return p -> p.comisionistaId().equals(comisionistaId) && p.relacionVigente();
    }

    private DetallePropuesta detalleActual(UUID propuestaId, Instant ahora) {
        return detalle(repositorio.buscar(propuestaId).orElseThrow(PropuestaNoEncontradaException::new), ahora);
    }

    private DetallePropuesta detalle(Propuesta p, Instant ahora) {
        return new DetallePropuesta(efectiva(p, ahora), repositorio.historial(p.id()));
    }

    /** Muestra como VENCIDA la propuesta vigente cuya fecha ya pasó aunque el job no la haya marcado. */
    private static Propuesta efectiva(Propuesta p, Instant ahora) {
        if (!p.vencidaEn(ahora)) {
            return p;
        }
        return new Propuesta(p.id(), p.asignacionId(), p.relacionVigente(), p.clienteId(), p.clienteNombre(),
                p.comisionistaId(), p.comisionistaNombre(), p.estrategiaId(), p.estrategiaNombre(), p.titulo(),
                p.nota(), EstadoPropuesta.VENCIDA, p.motivoRechazo(), p.ordenes(), p.creadaEn(), p.venceEn(),
                p.actualizadaEn());
    }

    private static Map<String, String> datosAuditoria(Propuesta p) {
        Map<String, String> datos = new LinkedHashMap<>();
        datos.put("clienteId", p.clienteId().toString());
        datos.put("comisionistaId", p.comisionistaId().toString());
        datos.put("ordenes", p.ordenes().stream()
                .map(o -> o.lado() + " " + o.cantidad() + " " + o.ticker() + " " + o.tipo())
                .collect(Collectors.joining("; ")));
        return datos;
    }

    private static String texto(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        return valor.strip();
    }
}
