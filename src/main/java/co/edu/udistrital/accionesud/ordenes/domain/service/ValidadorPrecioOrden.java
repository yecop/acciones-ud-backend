package co.edu.udistrital.accionesud.ordenes.domain.service;

import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import java.math.BigDecimal;

/** Reglas únicas para los precios de órdenes, alineadas con NUMERIC(18,4). */
public final class ValidadorPrecioOrden {
    private ValidadorPrecioOrden() { }

    public static void validar(TipoOrden tipo, BigDecimal precioLimite, BigDecimal precioStop) {
        validarRango(precioLimite, "precioLimite");
        validarRango(precioStop, "precioStop");
        if (tipo == TipoOrden.MARKET && (precioLimite != null || precioStop != null)) {
            throw new ValidacionException("precio", "MARKET no admite precioLimite ni precioStop");
        }
        if (tipo == TipoOrden.LIMIT && (precioLimite == null || precioLimite.signum() <= 0)) {
            throw new ValidacionException("precioLimite", "es obligatorio y debe ser mayor que 0 para LIMIT");
        }
        if (tipo == TipoOrden.LIMIT && precioStop != null) {
            throw new ValidacionException("precioStop", "no se admite para LIMIT");
        }
        if ((tipo == TipoOrden.STOP_LOSS || tipo == TipoOrden.TAKE_PROFIT)
                && (precioStop == null || precioStop.signum() <= 0)) {
            throw new ValidacionException("precioStop", "es obligatorio y debe ser mayor que 0 para este tipo");
        }
        if ((tipo == TipoOrden.STOP_LOSS || tipo == TipoOrden.TAKE_PROFIT) && precioLimite != null) {
            throw new ValidacionException("precioLimite", "no se admite para órdenes condicionales");
        }
    }

    private static void validarRango(BigDecimal precio, String campo) {
        if (precio != null && (precio.signum() <= 0 || precio.scale() > 4
                || precio.precision() - precio.scale() > 14)) {
            throw new ValidacionException(campo, "debe ser positivo y caber en NUMERIC(18,4)");
        }
    }
}
