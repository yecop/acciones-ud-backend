package co.edu.udistrital.accionesud.suscripciones.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Suscripción de un inversionista a un plan.
 *
 * @param proveedorSuscripcionId id de la suscripción en Stripe ({@code sub_...}); llega con el webhook.
 * @param sesionPagoId           sesión de Stripe Checkout ({@code cs_...}) que la originó.
 * @param terminaEn              fin del periodo pagado o momento en que terminó; informativo.
 */
public record Suscripcion(UUID id, UUID inversionistaId, Plan plan, EstadoSuscripcion estado, Instant iniciaEn,
                          Instant terminaEn, String proveedorSuscripcionId, String sesionPagoId, Instant creadaEn) {

    public Suscripcion {
        Objects.requireNonNull(id);
        Objects.requireNonNull(inversionistaId);
        Objects.requireNonNull(plan);
        Objects.requireNonNull(estado);
        Objects.requireNonNull(iniciaEn);
        Objects.requireNonNull(creadaEn);
    }

    public static Suscripcion pendiente(UUID inversionistaId, Plan plan, Instant ahora) {
        return new Suscripcion(UUID.randomUUID(), inversionistaId, plan, EstadoSuscripcion.PENDIENTE, ahora, null,
                null, null, ahora);
    }

    public Suscripcion conEstado(EstadoSuscripcion nuevo) {
        return new Suscripcion(id, inversionistaId, plan, nuevo, iniciaEn, terminaEn, proveedorSuscripcionId,
                sesionPagoId, creadaEn);
    }

    public Suscripcion activada(Instant ahora) {
        Instant inicio = estado == EstadoSuscripcion.PENDIENTE ? ahora : iniciaEn;
        Instant fin = terminaEn != null && terminaEn.isAfter(inicio) ? terminaEn : null;
        return new Suscripcion(id, inversionistaId, plan, EstadoSuscripcion.ACTIVA, inicio, fin,
                proveedorSuscripcionId, sesionPagoId, creadaEn);
    }

    public Suscripcion terminada(Instant cuando) {
        return new Suscripcion(id, inversionistaId, plan, EstadoSuscripcion.CANCELADA, iniciaEn, finValido(cuando),
                proveedorSuscripcionId, sesionPagoId, creadaEn);
    }

    /** Fin del periodo; se ignora si no es posterior al inicio (CHECK de la tabla). */
    public Suscripcion conTerminaEn(Instant fin) {
        return new Suscripcion(id, inversionistaId, plan, estado, iniciaEn, fin == null ? terminaEn : finValido(fin),
                proveedorSuscripcionId, sesionPagoId, creadaEn);
    }

    public Suscripcion conProveedor(String suscripcionProveedor) {
        String valor = proveedorSuscripcionId != null || suscripcionProveedor == null
                ? proveedorSuscripcionId : suscripcionProveedor;
        return new Suscripcion(id, inversionistaId, plan, estado, iniciaEn, terminaEn, valor, sesionPagoId, creadaEn);
    }

    public Suscripcion conSesion(String sesion) {
        return new Suscripcion(id, inversionistaId, plan, estado, iniciaEn, terminaEn, proveedorSuscripcionId, sesion,
                creadaEn);
    }

    private Instant finValido(Instant fin) {
        return fin != null && fin.isAfter(iniciaEn) ? fin : terminaEn;
    }
}
