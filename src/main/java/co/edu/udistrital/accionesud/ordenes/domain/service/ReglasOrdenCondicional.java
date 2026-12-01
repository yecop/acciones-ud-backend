package co.edu.udistrital.accionesud.ordenes.domain.service;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;

/** Reglas de dirección del disparador, compartidas por validación y evaluación. */
public final class ReglasOrdenCondicional {
    private ReglasOrdenCondicional() { }

    public static void validarNivel(TipoOrden tipo, LadoOrden lado, BigDecimal precioActual,
                                    BigDecimal precioStop) {
        if (tipo != TipoOrden.STOP_LOSS && tipo != TipoOrden.TAKE_PROFIT) return;
        if (precioActual == null) {
            throw new ValidacionException("precioStop", "requiere una cotización actual para validar el disparador");
        }
        int comparacion = precioStop.compareTo(precioActual);
        boolean arriba = (tipo == TipoOrden.STOP_LOSS && lado == LadoOrden.COMPRA)
                || (tipo == TipoOrden.TAKE_PROFIT && lado == LadoOrden.VENTA);
        if ((arriba && comparacion <= 0) || (!arriba && comparacion >= 0)) {
            String direccion = arriba ? "mayor" : "menor";
            throw new ValidacionException("precioStop", "debe ser " + direccion
                    + " que la cotización actual para " + tipo + " " + lado);
        }
    }

    public static boolean cumplida(TipoOrden tipo, LadoOrden lado,
                                   BigDecimal precioActual, BigDecimal precioStop) {
        if (tipo == TipoOrden.STOP_LOSS) {
            return lado == LadoOrden.COMPRA
                    ? precioActual.compareTo(precioStop) >= 0
                    : precioActual.compareTo(precioStop) <= 0;
        }
        if (tipo == TipoOrden.TAKE_PROFIT) {
            return lado == LadoOrden.COMPRA
                    ? precioActual.compareTo(precioStop) <= 0
                    : precioActual.compareTo(precioStop) >= 0;
        }
        return false;
    }
}
