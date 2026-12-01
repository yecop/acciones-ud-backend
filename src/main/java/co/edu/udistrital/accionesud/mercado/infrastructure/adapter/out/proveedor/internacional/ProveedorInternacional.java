package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.internacional;

import co.edu.udistrital.accionesud.mercado.domain.model.Cotizacion;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ProveedorDatosMercadoPort.EstadoReportado;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Contrato interno para los proveedores de mercados internacionales (LSE, TSE, ASX).
 *
 * <p>Cada implementación (Alpha Vantage, Finnhub, Polygon) encapsula su llamada
 * HTTP. El orquestador {@code ProveedorInternacionalConRespaldo} las encadena por
 * prioridad para aplicar failover.</p>
 */
public interface ProveedorInternacional {

    /** Nombre del proveedor, para trazabilidad. */
    String nombre();

    /** Indica si el proveedor tiene credenciales para operar. */
    boolean estaDisponible();

    /**
     * Indica si el proveedor cubre el mercado dado en su plan. Por defecto {@code true}
     * (los proveedores de la cadena de SCRUM-23 cubren LSE, TSE y ASX). Un proveedor con
     * cobertura parcial (p. ej. Marketstack, cuyo plan gratuito solo cubre LSE) lo restringe,
     * para que el orquestador no gaste su cuota en mercados que igualmente fallarían.
     */
    default boolean soporta(CodigoMercado codigo) {
        return true;
    }

    /**
     * Tiempo mínimo antes de volver a pedirle a este proveedor la cotización de un mismo ticker.
     * Por defecto {@link Duration#ZERO} (se consulta en cada ciclo). Los proveedores de datos de
     * cierre (EOD) lo amplían: su dato solo cambia una vez por día y reconsultarlo gastaría cuota.
     */
    default Duration intervaloMinimoReconsulta() {
        return Duration.ZERO;
    }

    /**
     * Consulta el estado del mercado dado.
     *
     * @return el estado reportado, o vacío si el proveedor no pudo responder.
     */
    Optional<EstadoReportado> consultar(CodigoMercado codigo);

    /**
     * Cotiza un símbolo (SCRUM-24). Usa la API sin la caché TTL del cliente HTTP; el
     * limitador de cuota lo aplica quien invoca ({@code AdaptadorInternacionalDatos}).
     *
     * @param simbolo    símbolo en el formato del proveedor (ticker + sufijo de la bolsa).
     * @param ticker     ticker de la plataforma con el que se guarda la cotización.
     * @param recibidoEn instante con el que se marca {@code actualizadoEn}.
     * @return la cotización, o vacío si el proveedor no tiene un dato utilizable.
     */
    Optional<Cotizacion> cotizar(String simbolo, String ticker, Instant recibidoEn);
}
