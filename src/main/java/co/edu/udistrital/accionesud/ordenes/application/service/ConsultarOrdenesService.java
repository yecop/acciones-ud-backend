package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.HistorialOrden;
import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenResumen;
import co.edu.udistrital.accionesud.ordenes.application.dto.PaginaOrdenes;
import co.edu.udistrital.accionesud.ordenes.application.dto.TransaccionOrden;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ConsultaOrdenesPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public class ConsultarOrdenesService {
    private static final int TAMANO_MAXIMO = 100;
    private final ConsultaOrdenesPort ordenes;
    private final TransaccionPort transaccion;
    private final TrazabilidadPort trazabilidad;

    public ConsultarOrdenesService(ConsultaOrdenesPort ordenes, TransaccionPort transaccion,
                                   TrazabilidadPort trazabilidad) {
        this.ordenes = Objects.requireNonNull(ordenes);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
    }

    public PaginaOrdenes<OrdenResumen> listar(UUID inversionistaId, String estado, String ticker,
                                               Instant desde, Instant hasta, int pagina, int tamano) {
        validarPagina(pagina, tamano);
        if (desde != null && hasta != null && desde.isAfter(hasta))
            throw new ValidacionException("desde", "no puede ser posterior a hasta");
        return ordenes.listar(inversionistaId, estado == null ? null : estado.trim().toUpperCase(Locale.ROOT),
                ticker == null ? null : ticker.trim(), desde, hasta, pagina, tamano);
    }

    public OrdenResumen buscar(UUID inversionistaId, UUID ordenId) {
        return ordenes.buscar(inversionistaId, ordenId).orElseThrow(
                co.edu.udistrital.accionesud.ordenes.domain.exception.OrdenNoEncontradaException::new);
    }

    public PaginaOrdenes<HistorialOrden> historial(UUID inversionistaId, UUID ordenId, int pagina, int tamano) {
        validarPagina(pagina, tamano); return ordenes.historial(inversionistaId, ordenId, pagina, tamano);
    }

    public PaginaOrdenes<TransaccionOrden> transacciones(UUID inversionistaId, UUID ordenId, int pagina, int tamano) {
        validarPagina(pagina, tamano); return ordenes.transacciones(inversionistaId, ordenId, pagina, tamano);
    }

    public void cancelar(UUID inversionistaId, UUID ordenId, UUID actorId) {
        transaccion.enTransaccion(() -> ordenes.cancelar(inversionistaId, ordenId, actorId,
                trazabilidad.traceIdActual()));
    }

    private static void validarPagina(int pagina, int tamano) {
        if (pagina < 0) throw new ValidacionException("pagina", "debe ser cero o mayor");
        if (tamano < 1 || tamano > TAMANO_MAXIMO)
            throw new ValidacionException("tamano", "debe estar entre 1 y 100");
        if (pagina > Integer.MAX_VALUE / tamano)
            throw new ValidacionException("pagina", "el desplazamiento solicitado es demasiado grande");
    }
}
