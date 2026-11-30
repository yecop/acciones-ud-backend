package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.port.in.EnviarOrdenAlpacaUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.OrdenLocal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorFillsPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.UltimoEstadoPort;
import co.edu.udistrital.accionesud.ordenes.domain.exception.BrokerOrdenesIncertidumbreException;
import co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenAlpacaRechazadaException;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.ResultadoAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.evento.MetadatosEvento;
import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Orquestador T1→T2 (SCRUM-43, [C16-MAYOR]). T1 confirma la orden local antes de cualquier HTTP;
 * T2 confirma la aceptación del broker en otra transacción, sin dejar BD abierta durante la llamada.
 */
public class EnviarOrdenAlpacaService implements EnviarOrdenAlpacaUseCase {

    private final TransaccionPort transaccion;
    private final OrdenAlpacaRepositoryPort ordenes;
    private final BrokerOrdenesPort broker;
    private final ProveedorFillsPort proveedorFills;
    private final UltimoEstadoPort ultimoEstado;
    private final SincronizadorOrdenesService sincronizador;
    private final PublicadorEventosPort eventos;
    private final RegistradorAuditoria auditoria;
    private final TrazabilidadPort trazabilidad;
    private final Clock reloj;

    public EnviarOrdenAlpacaService(TransaccionPort transaccion, OrdenAlpacaRepositoryPort ordenes,
                                    BrokerOrdenesPort broker, ProveedorFillsPort proveedorFills,
                                    UltimoEstadoPort ultimoEstado, SincronizadorOrdenesService sincronizador,
                                    PublicadorEventosPort eventos, RegistradorAuditoria auditoria,
                                    TrazabilidadPort trazabilidad, Clock reloj) {
        this.transaccion = Objects.requireNonNull(transaccion);
        this.ordenes = Objects.requireNonNull(ordenes);
        this.broker = Objects.requireNonNull(broker);
        this.proveedorFills = Objects.requireNonNull(proveedorFills);
        this.ultimoEstado = Objects.requireNonNull(ultimoEstado);
        this.sincronizador = Objects.requireNonNull(sincronizador);
        this.eventos = Objects.requireNonNull(eventos);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
        this.reloj = Objects.requireNonNull(reloj);
    }

    @Override
    public OrdenBroker.Respuesta enviar(OrdenLocal orden) {
        String clientOrderId = orden.clientOrderId();
        transaccion.enTransaccion(() -> {
            if (ordenes.buscarPorClientOrderId(clientOrderId).isPresent()) {
                return null; // Solicitud duplicada: la adopción se hace con GET en el adaptador.
            }
            ordenes.insertar(orden);
            auditoria.exitoso(orden.creadaPorId(), "ORDEN_CREADA", "ORDEN", clientOrderId,
                    Map.of("clientOrderId", clientOrderId, "ticker", orden.ticker()));
            eventos.publicar(new Eventos.OrdenCreada(auditoria.metadatosEvento(orden.creadaPorId()),
                    orden.id(), orden.cuentaId(), orden.ticker(), orden.lado().name(),
                    orden.cantidad(), orden.tipo().name()));
            return null;
        });

        OrdenBroker.Solicitud solicitud = new OrdenBroker.Solicitud(clientOrderId, orden.ticker(), orden.lado(),
                orden.cantidad(), orden.tipo(), orden.precioLimite(), orden.precioStop());
        OrdenBroker.Respuesta respuesta;
        try {
            respuesta = broker.enviar(solicitud);
        } catch (OrdenAlpacaRechazadaException e) {
            transaccion.enTransaccion(() -> {
                ordenes.marcarRechazo(clientOrderId, e.motivo(), trazabilidad.traceIdActual());
                auditoria.registrar(orden.creadaPorId(), "RECHAZADO", "ORDEN", clientOrderId,
                        ResultadoAuditoria.RECHAZADO, detalle(clientOrderId, e.motivo()));
                publicarCambio(orden, clientOrderId, OrdenBroker.Estado.RECHAZADA, "rejected", e.motivo());
                return null;
            });
            throw e;
        } catch (BrokerOrdenesNoDisponibleException e) {
            boolean incierto = e instanceof BrokerOrdenesIncertidumbreException;
            String motivo = "PROVEEDOR_NO_DISPONIBLE";
            String estado = incierto ? "unknown" : "fallo";
            transaccion.enTransaccion(() -> {
                if (incierto) {
                    ordenes.marcarRevision(clientOrderId, motivo, trazabilidad.traceIdActual());
                } else {
                    ordenes.marcarFallo(clientOrderId, motivo, trazabilidad.traceIdActual());
                }
                auditoria.registrar(orden.creadaPorId(), "FALLIDO", "ORDEN", clientOrderId,
                        ResultadoAuditoria.FALLIDO, detalle(clientOrderId, estado));
                publicarCambio(orden, clientOrderId, OrdenBroker.Estado.ACEPTADA, estado, motivo);
                return null;
            });
            throw e;
        }

        auditoria.exitoso(orden.creadaPorId(), "ORDEN_ENVIADA", "ORDEN", clientOrderId,
                Map.of("clientOrderId", clientOrderId,
                        "idExterno", respuesta.idExterno() == null ? "(sin id)" : respuesta.idExterno()));

        EstadoExterno externo = ultimoEstado.ultimoEstado(clientOrderId).orElse(EstadoExterno.UNKNOWN);
        List<FillReal> fills = List.of();
        if (respuesta.idExterno() != null && externo.tieneEjecucion()) {
            try {
                fills = proveedorFills.consultarFills(respuesta.idExterno());
            } catch (BrokerOrdenesNoDisponibleException e) {
                transaccion.enTransaccion(() -> {
                    ordenes.marcarRevision(clientOrderId, "FILLS_NO_DISPONIBLES", trazabilidad.traceIdActual());
                    auditoria.registrar(orden.creadaPorId(), "FALLIDO", "ORDEN", clientOrderId,
                            ResultadoAuditoria.FALLIDO, detalle(clientOrderId, "fills no disponibles"));
                    return null;
                });
                return respuesta;
            }
        }

        List<FillReal> fillsParaGuardar = fills;
        try {
            transaccion.enTransaccion(() -> {
                sincronizador.aplicar(clientOrderId, respuesta, externo, fillsParaGuardar);
                return null;
            });
        } catch (RuntimeException e) {
            // [C6-CRÍTICO] Si T2 falla, se deja pendiente para el reconciliador; nunca se reenvía.
            transaccion.enTransaccion(() -> {
                ordenes.marcarRevision(clientOrderId, "GUARDADO_FALLIDO", trazabilidad.traceIdActual());
                auditoria.registrar(orden.creadaPorId(), "FALLIDO", "ORDEN", clientOrderId,
                        ResultadoAuditoria.FALLIDO, detalle(clientOrderId, "guardado fallido"));
                return null;
            });
        }
        return respuesta;
    }

    private void publicarCambio(OrdenLocal orden, String clientOrderId, OrdenBroker.Estado estado,
                                String estadoExterno, String motivo) {
        MetadatosEvento meta = new MetadatosEvento(
                SincronizadorOrdenesService.idDeterminista("alpaca-estado:" + clientOrderId + ":" + estadoExterno),
                reloj.instant(), trazabilidad.traceIdActual(), orden.creadaPorId());
        eventos.publicar(new Eventos.OrdenEstadoCambiado(meta, orden.id(), orden.cuentaId(),
                "PENDIENTE", estadoExterno, motivo));
    }

    private Map<String, String> detalle(String clientOrderId, String motivo) {
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("clientOrderId", clientOrderId);
        detalle.put("motivo", motivo);
        return detalle;
    }
}
