package co.edu.udistrital.accionesud.mercado.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Restricción de mercado vigente en una ventana temporal absoluta (UTC).
 *
 * <p>La ventana es semiabierta: {@code [iniciaEn, terminaEn)}. Un {@code terminaEn} nulo
 * significa que la restricción permanece vigente hasta su baja explícita. Se compara contra
 * {@link Instant} para que las zonas IANA y el horario de verano no desplacen la ventana.</p>
 */
public final class RestriccionMercado {

    private final UUID id;
    private final Instant iniciaEn;
    private final Instant terminaEn;
    private final String motivo;

    public RestriccionMercado(UUID id, Instant iniciaEn, Instant terminaEn, String motivo) {
        this.id = id;
        this.iniciaEn = Objects.requireNonNull(iniciaEn, "El inicio de la restricción es obligatorio");
        this.terminaEn = terminaEn;
        this.motivo = Objects.requireNonNull(motivo, "El motivo de la restricción es obligatorio");
        if (motivo.isBlank()) {
            throw new IllegalArgumentException("El motivo de la restricción no puede estar vacío");
        }
        if (terminaEn != null && !terminaEn.isAfter(iniciaEn)) {
            throw new IllegalArgumentException("El fin de la restricción debe ser posterior al inicio");
        }
    }

    public static RestriccionMercado nueva(Instant iniciaEn, Instant terminaEn, String motivo) {
        return new RestriccionMercado(UUID.randomUUID(), iniciaEn, terminaEn, motivo);
    }

    public boolean vigenteEn(Instant instante) {
        Objects.requireNonNull(instante, "El instante es obligatorio");
        return !instante.isBefore(iniciaEn) && (terminaEn == null || instante.isBefore(terminaEn));
    }

    public Restriccion comoRestriccion() {
        return Restriccion.de("RESTRICCION_MERCADO", motivo);
    }

    public UUID id() {
        return id;
    }

    public Instant iniciaEn() {
        return iniciaEn;
    }

    public Instant terminaEn() {
        return terminaEn;
    }

    public String motivo() {
        return motivo;
    }
}
