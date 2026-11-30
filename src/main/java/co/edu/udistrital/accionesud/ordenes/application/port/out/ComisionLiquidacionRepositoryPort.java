package co.edu.udistrital.accionesud.ordenes.application.port.out;

import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionLiquidada;

import java.util.Optional;
import java.util.UUID;

/** Persistencia de comisiones liquidadas (SCRUM-45). */
public interface ComisionLiquidacionRepositoryPort {

    /** Identidades tal como quedaron grabadas en la orden, no como estén hoy en la asignación. */
    record DatosOrdenComision(UUID inversionistaId, UUID comisionistaId) {
    }

    /** Datos de la orden; vacío si la orden no existe. */
    Optional<DatosOrdenComision> buscarDatosOrden(UUID ordenId);

    /** Comisión persistida para la transacción, si ya se liquidó. */
    Optional<ComisionLiquidada> buscarPorTransaccion(UUID transaccionId);

    /**
     * {@code true} solo si la transacción existe, pertenece a la orden indicada y no es simulada.
     * La bandera {@code simulada} de la BD es la fuente autoritativa, no la del llamador.
     */
    boolean existeTransaccionReal(UUID transaccionId, UUID ordenId);

    /**
     * Inserta la comisión si la transacción no tiene ya una.
     *
     * @return {@code true} solo si esta llamada insertó la fila.
     */
    boolean guardar(ComisionLiquidada comision);

    /** Número de comisiones de la transacción; sirve para comprobar idempotencia. */
    int contarPorTransaccion(UUID transaccionId);
}
