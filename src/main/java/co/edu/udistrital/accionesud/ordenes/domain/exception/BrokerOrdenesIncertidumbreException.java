package co.edu.udistrital.accionesud.ordenes.domain.exception;

import co.edu.udistrital.accionesud.shared.domain.exception.BrokerOrdenesNoDisponibleException;

/**
 * El resultado del POST es incierto: Alpaca pudo aceptar la orden y perdimos la respuesta.
 * El caso de uso debe dejar la orden en {@code EN_REVISION (8)} y seguir reconciliando, nunca
 * marcar {@code FALLIDA (9)} ni reenviar a ciegas.
 */
public class BrokerOrdenesIncertidumbreException extends BrokerOrdenesNoDisponibleException {

    public BrokerOrdenesIncertidumbreException(String mensaje) {
        super(mensaje);
    }
}
