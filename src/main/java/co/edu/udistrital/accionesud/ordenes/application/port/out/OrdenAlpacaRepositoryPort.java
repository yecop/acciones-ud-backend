package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia de la orden de EE. UU. y de los efectos de la sincronización con Alpaca (SCRUM-43).
 * El puerto no expone JDBC: las pruebas usan un repositorio en memoria con el mismo contrato.
 */
public interface OrdenAlpacaRepositoryPort {

    /** T1: inserta la orden con {@code client_order_id = id::text} y su historial inicial. */
    void insertar(OrdenLocal orden);

    Optional<OrdenLocal> buscarPorClientOrderId(String clientOrderId);

    /** Id real de Alpaca ya persistido, si lo hay (para cancelar sin inventar un id). */
    Optional<String> buscarIdExterno(String clientOrderId);

    /** Marca del primer POST persistida; se usa para la ventana de observación del reenvío. */
    Optional<Instant> primerIntentoEn(String clientOrderId);

    /** Órdenes con aceptación no confirmada o estado incierto, para el reconciliador. */
    List<OrdenLocal> pendientesDeSincronizacion();

    /**
     * [C8-MAYOR] Registra atómicamente el intento ANTES del POST y devuelve el nuevo contador.
     * Devuelve {@code 0} si la orden ya no admite envío (por ejemplo, porque fue cancelada).
     */
    int registrarIntento(String clientOrderId, Instant ahora);

    /** Contador actual persistido (0 si nunca se intentó). */
    int intentosEnvio(String clientOrderId);

    /** T2: aplica el estado/fills con guarda de monotonía y UNIQUE reales. */
    ResultadoGuardado guardar(DatosSincronizacion datos);

    /** Cierre de un envío incierto o fallido sin aceptación confirmada. */
    void marcarRevision(String clientOrderId, String motivo, String traceId);

    void marcarFallo(String clientOrderId, String motivo, String traceId);

    void marcarRechazo(String clientOrderId, String motivo, String traceId);

    record OrdenLocal(UUID id, UUID cuentaId, Integer accionId, UUID creadaPorId, String ticker,
                      OrdenBroker.Lado lado, int cantidad, OrdenBroker.Tipo tipo,
                      BigDecimal precioLimite, BigDecimal precioStop, String traceId) {

        public String clientOrderId() {
            return id.toString();
        }
    }

    record FillReal(String idExterno, int cantidad, BigDecimal precio, Instant ejecutadaEn) {
    }

    record DatosSincronizacion(String clientOrderId, String idExterno, EstadoExterno estadoExterno,
                               OrdenBroker.Estado estadoBroker, int cantidadEjecutada,
                               BigDecimal precioPromedio, String motivoRechazo,
                               List<FillReal> fills, String traceId, Instant ahora) {
    }

    /**
     * @param estadoActualizado   false si la guarda de monotonía omitió el cambio de estado.
     * @param fillNuevo           true si se insertó al menos una fila nueva en {@code orden_ejecucion}.
     * @param conflictoIdExterno  true si el id real ya pertenece a otra orden ([C14-MAYOR]).
     * @param estadoPrevio        estado externo previamente persistido (puede ser null).
     */
    record ResultadoGuardado(boolean estadoActualizado, boolean fillNuevo, boolean conflictoIdExterno,
                             EstadoExterno estadoPrevio, BigDecimal cantidadTotal,
                             BigDecimal precioMedio, String referenciaExterna) {
    }
}
