package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.port.in.ReconciliarOrdenesUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorFillsPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.TrazabilidadWorkerPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.UltimoEstadoPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.ResultadoAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Worker de reconciliación (SCRUM-43). Solo consulta: nunca reenvía un POST a ciegas. Los estados
 * finales dejan de reconciliarse y todo fallo del GET deja la orden en revisión.
 */
public class ReconciliarOrdenesService implements ReconciliarOrdenesUseCase {
    private static final System.Logger LOG = System.getLogger(ReconciliarOrdenesService.class.getName());

    private static final int MAX_TRAZA = 64;

    private final TransaccionPort transaccion;
    private final OrdenAlpacaRepositoryPort ordenes;
    private final BrokerOrdenesPort broker;
    private final ProveedorFillsPort proveedorFills;
    private final UltimoEstadoPort ultimoEstado;
    private final PublicadorEventosPort eventos;
    private final RegistroAuditoriaPort registroAuditoria;
    private final TrazabilidadWorkerPort trazabilidadWorker;
    private final Clock reloj;

    public ReconciliarOrdenesService(TransaccionPort transaccion, OrdenAlpacaRepositoryPort ordenes,
                                     BrokerOrdenesPort broker, ProveedorFillsPort proveedorFills,
                                     UltimoEstadoPort ultimoEstado, PublicadorEventosPort eventos,
                                     RegistroAuditoriaPort registroAuditoria,
                                     TrazabilidadWorkerPort trazabilidadWorker, Clock reloj) {
        this.transaccion = Objects.requireNonNull(transaccion);
        this.ordenes = Objects.requireNonNull(ordenes);
        this.broker = Objects.requireNonNull(broker);
        this.proveedorFills = Objects.requireNonNull(proveedorFills);
        this.ultimoEstado = Objects.requireNonNull(ultimoEstado);
        this.eventos = Objects.requireNonNull(eventos);
        this.registroAuditoria = Objects.requireNonNull(registroAuditoria);
        this.trazabilidadWorker = Objects.requireNonNull(trazabilidadWorker);
        this.reloj = Objects.requireNonNull(reloj);
    }

    @Override
    public void reconciliar() {
        for (OrdenLocal orden : ordenes.pendientesDeSincronizacion()) {
            try {
                reconciliar(orden);
            } catch (RuntimeException e) {
                // Una orden con problemas no debe frenar la reconciliación de las demás.
                LOG.log(System.Logger.Level.ERROR, "No se pudo reconciliar la orden " + orden.clientOrderId(), e);
            }
        }
    }

    private void reconciliar(OrdenLocal orden) {
        String clientOrderId = orden.clientOrderId();
        String traceId = ("reconcile-" + clientOrderId).substring(0,
                Math.min(MAX_TRAZA, ("reconcile-" + clientOrderId).length()));
        trazabilidadWorker.establecer(traceId);
        TrazabilidadPort trazabilidad = () -> traceId;
        RegistradorAuditoria auditoria = new RegistradorAuditoria(registroAuditoria, trazabilidad, reloj);
        SincronizadorOrdenesService sincronizador = new SincronizadorOrdenesService(
                ordenes, eventos, auditoria, trazabilidad, reloj);

        Optional<OrdenBroker.Respuesta> respuesta;
        try {
            respuesta = broker.consultar(clientOrderId);
        } catch (BrokerOrdenesNoDisponibleException e) {
            fallo(clientOrderId, "GET_NO_DISPONIBLE", traceId, auditoria);
            return;
        }
        if (respuesta.isEmpty()) {
            fallo(clientOrderId, "NO_EXISTE_EN_PROVEEDOR", traceId, auditoria);
            return;
        }

        EstadoExterno externo = ultimoEstado.ultimoEstado(clientOrderId).orElse(EstadoExterno.UNKNOWN);
        List<FillReal> fills = List.of();
        if (respuesta.get().idExterno() != null && externo.tieneEjecucion()) {
            try {
                fills = proveedorFills.consultarFills(respuesta.get().idExterno());
            } catch (BrokerOrdenesNoDisponibleException e) {
                fallo(clientOrderId, "FILLS_NO_DISPONIBLES", traceId, auditoria);
                return;
            }
        }
        OrdenBroker.Respuesta datos = respuesta.get();
        List<FillReal> fillsParaGuardar = fills;
        try {
            transaccion.enTransaccion(() -> {
                sincronizador.aplicar(clientOrderId, datos, externo, fillsParaGuardar);
                return null;
            });
        } catch (RuntimeException e) {
            fallo(clientOrderId, "GUARDADO_FALLIDO", traceId, auditoria);
        }
    }

    private void fallo(String clientOrderId, String motivo, String traceId, RegistradorAuditoria auditoria) {
        transaccion.enTransaccion(() -> {
            ordenes.marcarRevision(clientOrderId, motivo, traceId);
            auditoria.registrar(null, "FALLIDO", "ORDEN", clientOrderId, ResultadoAuditoria.FALLIDO,
                    detalle(clientOrderId, motivo));
            return null;
        });
    }

    private Map<String, String> detalle(String clientOrderId, String motivo) {
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("clientOrderId", clientOrderId);
        detalle.put("motivo", motivo);
        return detalle;
    }
}
