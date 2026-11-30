package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.DatosSincronizacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.FillReal;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort.ResultadoGuardado;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.ResultadoAuditoria;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.evento.MetadatosEvento;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * T2: aplica la aceptación del broker en BD y publica los eventos de dominio. Se ejecuta dentro de
 * una transacción corta, separada de T1 y de la llamada HTTP.
 *
 * <p>[C5-CRÍTICO] Los ids de los eventos son deterministas: sobreviven a reintentos y reinicios.
 * [C6-CRÍTICO] La guarda de monotonía vive en el repositorio; aquí solo se audita la omisión.</p>
 */
public class SincronizadorOrdenesService {

    private final OrdenAlpacaRepositoryPort ordenes;
    private final co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort eventos;
    private final RegistradorAuditoria auditoria;
    private final TrazabilidadPort trazabilidad;
    private final Clock reloj;

    public SincronizadorOrdenesService(OrdenAlpacaRepositoryPort ordenes,
                                       co.edu.udistrital.accionesud.shared.application.port.out.PublicadorEventosPort eventos,
                                       RegistradorAuditoria auditoria,
                                       TrazabilidadPort trazabilidad,
                                       Clock reloj) {
        this.ordenes = Objects.requireNonNull(ordenes);
        this.eventos = Objects.requireNonNull(eventos);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
        this.reloj = Objects.requireNonNull(reloj);
    }

    /** Aplica un estado observado (respuesta del POST, GET de reconciliación o adopción). */
    public ResultadoGuardado aplicar(String clientOrderId, OrdenBroker.Respuesta respuesta,
                                     EstadoExterno estadoExterno, List<FillReal> fills) {
        OrdenAlpacaRepositoryPort.OrdenLocal orden = ordenes.buscarPorClientOrderId(clientOrderId)
                .orElseThrow(() -> new IllegalStateException("La orden " + clientOrderId + " no existe localmente"));
        Instant ahora = reloj.instant();
        String traceId = trazabilidad.traceIdActual();
        DatosSincronizacion datos = new DatosSincronizacion(clientOrderId, respuesta.idExterno(),
                estadoExterno, respuesta.estado(), respuesta.cantidadEjecutada(), respuesta.precioPromedio(),
                recortar(respuesta.motivoRechazo()), fills == null ? List.of() : fills, traceId, ahora);
        ResultadoGuardado resultado = ordenes.guardar(datos);

        if (resultado.conflictoIdExterno()) {
            auditoria.registrar(null, "ID_EXTERNO_EN_CONFLICTO", "ORDEN", clientOrderId,
                    ResultadoAuditoria.FALLIDO, detalle(clientOrderId, "conflicto de id externo"));
            ordenes.marcarRevision(clientOrderId, "ID_EXTERNO_EN_CONFLICTO", trazabilidad.traceIdActual());
            return resultado;
        }
        if (!resultado.estadoActualizado()) {
            auditoria.registrar(null, "SINCRONIZACION_OMITIDA", "ORDEN", clientOrderId,
                    ResultadoAuditoria.EXITOSO, detalle(clientOrderId, "estado final no se degrada"));
            return resultado;
        }

        Map<String, String> detalle = detalle(clientOrderId, estadoExterno.valor());
        if (respuesta.idExterno() != null) {
            detalle.put("idExterno", respuesta.idExterno());
        }
        if (respuesta.motivoRechazo() != null) {
            detalle.put("motivo", recortar(respuesta.motivoRechazo()));
        }
        auditoria.exitoso(null, "ORDEN_ESTADO_SINCRONIZADO", "ORDEN", clientOrderId, detalle);

        String anterior = resultado.estadoPrevio() == null ? "PENDIENTE" : resultado.estadoPrevio().valor();
        MetadatosEvento metaEstado = new MetadatosEvento(
                idDeterminista("alpaca-estado:" + respuesta.idExterno() + ":" + estadoExterno.valor()),
                ahora, traceId, orden.creadaPorId());
        eventos.publicar(new Eventos.OrdenEstadoCambiado(metaEstado, orden.id(), orden.cuentaId(),
                anterior, estadoExterno.valor(), recortar(respuesta.motivoRechazo())));

        // [C5-CRÍTICO] Un solo OrdenEjecutada por fill final. Se publica al llegar a FILLED con
        // referencia real; el id determinista por referencia evita duplicados si se republica.
        if (estadoExterno == EstadoExterno.FILLED && resultado.referenciaExterna() != null
                && (resultado.fillNuevo() || resultado.estadoActualizado())) {
            MetadatosEvento metaEjecucion = new MetadatosEvento(
                    idDeterminista("alpaca-ejecucion:" + resultado.referenciaExterna()),
                    ahora, traceId, orden.creadaPorId());
            eventos.publicar(new Eventos.OrdenEjecutada(metaEjecucion, orden.id(), orden.cuentaId(),
                    orden.ticker(), resultado.cantidadTotal() == null ? 0 : resultado.cantidadTotal().intValue(),
                    resultado.precioMedio(), true));
        }
        return resultado;
    }

    public static UUID idDeterminista(String semilla) {
        return UUID.nameUUIDFromBytes(semilla.getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, String> detalle(String clientOrderId, String estado) {
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("clientOrderId", clientOrderId);
        detalle.put("estadoExterno", estado);
        return detalle;
    }

    private static String recortar(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        String limpio = texto.trim();
        return limpio.length() > 300 ? limpio.substring(0, 300) : limpio;
    }
}
