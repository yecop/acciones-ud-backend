package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.OrdenCreada;
import co.edu.udistrital.accionesud.ordenes.application.port.in.CrearOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.in.SimularOrdenUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenesPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Valida y registra una orden con su reserva y estado inicial en una unidad transaccional. */
public class CrearOrdenService implements CrearOrdenUseCase {
    private final SimularOrdenUseCase simulador;
    private final OrdenesPort ordenes;
    private final TransaccionPort transaccion;
    private final TrazabilidadPort trazabilidad;

    public CrearOrdenService(SimularOrdenUseCase simulador, OrdenesPort ordenes,
                             TransaccionPort transaccion, TrazabilidadPort trazabilidad) {
        this.simulador = Objects.requireNonNull(simulador);
        this.ordenes = Objects.requireNonNull(ordenes);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
    }

    @Override
    public OrdenCreada crear(UUID inversionistaId, UUID actorId, String ticker, LadoOrden lado,
                             UUID comisionistaId, TipoOrden tipo, int cantidad, BigDecimal precioLimite,
                             BigDecimal precioStop, String claveIdempotencia, boolean tieneComisionista) {
        if (claveIdempotencia == null || claveIdempotencia.isBlank() || claveIdempotencia.length() > 80) {
            throw new ValidacionException("Idempotency-Key", "es obligatoria y debe tener máximo 80 caracteres");
        }
        if (tipo != TipoOrden.MARKET && tipo != TipoOrden.LIMIT) {
            throw new ValidacionException("tipo", "SCRUM-38 permite MARKET y LIMIT");
        }
        validarPrecio(precioLimite, "precioLimite");
        validarPrecio(precioStop, "precioStop");
        String simbolo = ticker == null ? null : ticker.trim().toUpperCase(Locale.ROOT);
        String huella = huella(inversionistaId, simbolo, lado, tipo, cantidad, precioLimite, precioStop);
        return transaccion.enTransaccion(() -> {
            var repetida = ordenes.buscarPorClave(inversionistaId, claveIdempotencia, huella);
            if (repetida.isPresent()) return repetida.get();
            var simulacion = simulador.simular(inversionistaId, simbolo, lado, tipo, cantidad,
                    precioLimite, precioStop, tieneComisionista);
            if (!simulacion.fondosSuficientes()) {
                if (lado == LadoOrden.COMPRA) {
                    throw new co.edu.udistrital.accionesud.cuenta.domain.exception.FondosInsuficientesException();
                }
                throw new ValidacionException("cantidad", "supera las acciones disponibles");
            }
            BigDecimal reserva = lado == LadoOrden.COMPRA ? simulacion.comision().neto() : BigDecimal.ZERO;
            return ordenes.crear(inversionistaId, actorId, simbolo, lado, tipo, cantidad, precioLimite,
                    precioStop, simulacion.precioEstimado(), reserva,
                    simulacion.precioMercado().actualizadoEn(), claveIdempotencia, huella,
                    trazabilidad.traceIdActual(), comisionistaId);
        });
    }

    private static void validarPrecio(BigDecimal precio, String campo) {
        if (precio != null && (precio.signum() <= 0 || precio.scale() > 4
                || precio.precision() - precio.scale() > 14)) {
            throw new ValidacionException(campo, "debe ser positivo y caber en NUMERIC(18,4)");
        }
    }

    private static String huella(UUID usuario, String ticker, LadoOrden lado, TipoOrden tipo, int cantidad,
                                 BigDecimal limite, BigDecimal stop) {
        String datos = String.join("|", usuario.toString(), String.valueOf(ticker), String.valueOf(lado),
                String.valueOf(tipo), Integer.toString(cantidad), normalizar(limite), normalizar(stop));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(datos.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no está disponible", e);
        }
    }

    private static String normalizar(BigDecimal valor) { return valor == null ? "" : valor.stripTrailingZeros().toPlainString(); }
}
