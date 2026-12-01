package co.edu.udistrital.accionesud.suscripciones.application.port.out;

import co.edu.udistrital.accionesud.suscripciones.domain.model.Plan;
import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de planes, suscripciones, pagos y avisos procesados (V14). */
public interface SuscripcionesRepositoryPort {

    enum EstadoPago { APROBADO, RECHAZADO }

    List<Plan> planesActivos();

    Optional<Plan> planActivo(String codigo);

    /** Serializa las operaciones del inversionista hasta el fin de la transacción; {@code false} si no existe. */
    boolean bloquearInversionista(UUID inversionistaId);

    /** PENDIENTE o ACTIVA. */
    Optional<Suscripcion> vigenteDe(UUID inversionistaId);

    /** La más reciente, en cualquier estado. */
    Optional<Suscripcion> ultimaDe(UUID inversionistaId);

    /** Bloquea la fila hasta el fin de la transacción. */
    Optional<Suscripcion> bloquear(UUID suscripcionId);

    /** Bloquea la fila hasta el fin de la transacción. */
    Optional<Suscripcion> bloquearPorProveedor(String proveedorSuscripcionId);

    void guardar(Suscripcion suscripcion);

    void actualizar(Suscripcion suscripcion);

    /** {@code false} si ese aviso ya se había registrado ({@code evento_pago_procesado}). */
    boolean registrarAviso(String proveedor, String eventoId);

    /** {@code false} si ya existía un pago con esa referencia. */
    boolean registrarPago(UUID suscripcionId, BigDecimal monto, String moneda, EstadoPago estado, String referencia,
                          Instant pagadoEn);
}
