package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudEjecucionInternacional;
import co.edu.udistrital.accionesud.ordenes.application.port.in.EjecutarOrdenInternacionalUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.EjecucionInternacionalRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.ordenes.domain.model.TransaccionSimulada;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.evento.MetadatosEvento;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Orquesta la ejecución simulada de una orden internacional a través del broker común (SCRUM-44).
 *
 * <p>La transacción se consulta antes de enviar y el fill se inserta con control de unicidad: una
 * orden produce una sola ejecución, aunque el caso de uso se repita o haya concurrencia.</p>
 */
public class EjecutarOrdenInternacionalService implements EjecutarOrdenInternacionalUseCase {

    static final String PREFIJO_EJECUCION = "int-sim-";

    private final BrokerOrdenesPort broker;
    private final ProveedorEjecucionesSimuladasPort ejecuciones;
    private final EjecucionInternacionalRepositoryPort repositorio;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;
    private final PublicadorEventosPort publicador;
    private final TrazabilidadPort trazabilidad;

    public EjecutarOrdenInternacionalService(BrokerOrdenesPort broker,
                                             ProveedorEjecucionesSimuladasPort ejecuciones,
                                             EjecucionInternacionalRepositoryPort repositorio,
                                             TransaccionPort transaccion,
                                             RegistradorAuditoria auditoria,
                                             PublicadorEventosPort publicador,
                                             TrazabilidadPort trazabilidad) {
        this.broker = Objects.requireNonNull(broker);
        this.ejecuciones = Objects.requireNonNull(ejecuciones);
        this.repositorio = Objects.requireNonNull(repositorio);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.publicador = Objects.requireNonNull(publicador);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
    }

    @Override
    public ResultadoEjecucionInternacional ejecutar(SolicitudEjecucionInternacional solicitud) {
        Objects.requireNonNull(solicitud, "La solicitud es obligatoria");
        validarPrecios(solicitud);
        String traceId = trazabilidad.traceIdActual();

        // Una transacción real previa no puede convertirse en simulada por el conflicto de orden_id.
        if (repositorio.existeTransaccion(solicitud.ordenId())) {
            Optional<TransaccionSimulada> previa = repositorio.buscarTransaccion(solicitud.ordenId());
            if (previa.isPresent()) {
                // El reintento conserva el traceId original persistido y no publica otro evento.
                return desdeTransaccion(previa.get(), solicitud.ordenId(), previa.get().traceId());
            }
            throw new ValidacionException("orden",
                    "la orden ya tiene una transacción real; SCRUM-44 no la puede simular");
        }

        OrdenBroker.Respuesta respuesta = broker.enviar(new OrdenBroker.Solicitud(
                solicitud.ordenId().toString(), solicitud.ticker(), solicitud.lado(), solicitud.cantidad(),
                solicitud.tipo(), solicitud.precioLimite(), solicitud.precioStop()));
        if (respuesta.estado() != OrdenBroker.Estado.EJECUTADA
                && respuesta.estado() != OrdenBroker.Estado.PARCIALMENTE_EJECUTADA) {
            return sinEjecucion(respuesta, traceId);
        }

        EjecucionSimulada ejecucion = ejecuciones.obtener(respuesta.idCliente())
                .orElseThrow(() -> new IllegalStateException(
                        "El broker no entregó la ejecución simulada de la orden " + solicitud.ordenId()));

        return transaccion.enTransaccion(() -> {
            boolean insertada = repositorio.guardarEjecucion(ejecucion);
            TransaccionSimulada guardada = new TransaccionSimulada(UUID.randomUUID(), solicitud.ordenId(),
                    ejecucion.cantidad(), ejecucion.precio(), ejecucion.ejecutadaEn(),
                    ejecucion.idEjecucionExterna(), traceId, true);
            repositorio.guardarTransaccion(guardada);
            TransaccionSimulada persistida = repositorio.buscarTransaccion(solicitud.ordenId())
                    .orElse(guardada);

            if (insertada) {
                registrarYPublicar(solicitud, respuesta, ejecucion, traceId);
            }
            // La respuesta usa el traceId persistido, igual que la rama de reintento.
            return desdeTransaccion(persistida, solicitud, respuesta, ejecucion, persistida.traceId());
        });
    }

    private static void validarPrecios(SolicitudEjecucionInternacional solicitud) {
        if (solicitud.tipo() == OrdenBroker.Tipo.LIMIT && esNoPositivo(solicitud.precioLimite())) {
            throw new ValidacionException("precioLimite", "debe ser mayor que cero");
        }
        if ((solicitud.tipo() == OrdenBroker.Tipo.STOP_LOSS
                || solicitud.tipo() == OrdenBroker.Tipo.TAKE_PROFIT)
                && esNoPositivo(solicitud.precioStop())) {
            throw new ValidacionException("precioStop", "debe ser mayor que cero");
        }
    }

    private static boolean esNoPositivo(java.math.BigDecimal precio) {
        return precio == null || precio.signum() <= 0;
    }

    private void registrarYPublicar(SolicitudEjecucionInternacional solicitud,
                                    OrdenBroker.Respuesta respuesta, EjecucionSimulada ejecucion,
                                    String traceId) {
        auditoria.exitoso(solicitud.actorId(), "EJECUCION_INTERNACIONAL_SIMULADA", "ORDEN",
                solicitud.ordenId().toString(), Map.of(
                        "simulada", "true",
                        "mercado", ejecucion.mercadoCodigo(),
                        "mercadoAbierto", String.valueOf(ejecucion.mercadoAbierto()),
                        "idEjecucionExterna", ejecucion.idEjecucionExterna(),
                        "cantidad", String.valueOf(ejecucion.cantidad()),
                        "precio", ejecucion.precio().toPlainString(),
                        "ejecutadaEn", ejecucion.ejecutadaEn().toString()));

        UUID idEvento = UUID.nameUUIDFromBytes(
                ("scrum44-ejecucion:" + ejecucion.idEjecucionExterna()).getBytes(StandardCharsets.UTF_8));
        publicador.publicar(new Eventos.OrdenEjecutada(
                new MetadatosEvento(idEvento, ejecucion.ejecutadaEn(), traceId, solicitud.actorId()),
                solicitud.ordenId(), solicitud.cuentaId(), solicitud.ticker(), ejecucion.cantidad(),
                ejecucion.precio(), respuesta.estado() == OrdenBroker.Estado.EJECUTADA));
    }

    private static ResultadoEjecucionInternacional sinEjecucion(OrdenBroker.Respuesta respuesta,
                                                               String traceId) {
        return new ResultadoEjecucionInternacional(null, respuesta.idExterno(), null, null,
                respuesta.estado(), respuesta.cantidadEjecutada(), respuesta.precioPromedio(), null,
                traceId, respuesta.motivoRechazo(), false);
    }

    private static ResultadoEjecucionInternacional desdeTransaccion(TransaccionSimulada transaccion,
                                                                    UUID ordenId, String traceId) {
        String mercado = mercadoDesde(transaccion.referenciaExterna());
        return new ResultadoEjecucionInternacional(ordenId, idExternoDesde(mercado, ordenId),
                transaccion.referenciaExterna(), mercado, OrdenBroker.Estado.EJECUTADA,
                transaccion.cantidad(), transaccion.precio(), transaccion.ejecutadaEn(), traceId,
                null, transaccion.simulada());
    }

    private static ResultadoEjecucionInternacional desdeTransaccion(TransaccionSimulada transaccion,
                                                                    SolicitudEjecucionInternacional solicitud,
                                                                    OrdenBroker.Respuesta respuesta,
                                                                    EjecucionSimulada ejecucion,
                                                                    String traceId) {
        return new ResultadoEjecucionInternacional(solicitud.ordenId(), respuesta.idExterno(),
                transaccion.referenciaExterna(), ejecucion.mercadoCodigo(), respuesta.estado(),
                transaccion.cantidad(), transaccion.precio(), transaccion.ejecutadaEn(), traceId,
                null, transaccion.simulada());
    }

    private static String mercadoDesde(String referenciaExterna) {
        if (referenciaExterna == null || !referenciaExterna.startsWith(PREFIJO_EJECUCION)) {
            throw new IllegalStateException("Referencia externa de ejecución simulada no válida");
        }
        String resto = referenciaExterna.substring(PREFIJO_EJECUCION.length());
        int separador = resto.indexOf('-');
        if (separador < 1) {
            throw new IllegalStateException("Referencia externa de ejecución simulada no válida");
        }
        return resto.substring(0, separador);
    }

    private static String idExternoDesde(String mercado, UUID ordenId) {
        return "ord-int-sim-" + mercado + "-" + ordenId;
    }
}
