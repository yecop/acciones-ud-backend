package co.edu.udistrital.accionesud.comisionistas.domain.model;

import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Estrategia que un comisionista define para un cliente concreto. Pertenece a la asociación
 * ({@code estrategia_cliente.asignacion_id}): si la relación termina, deja de ser visible.
 */
public record Estrategia(UUID id, UUID asignacionId, UUID clienteId, String nombre, String descripcion,
                         EstadoEstrategia estado, Instant creadaEn) {

    public static final int MAX_NOMBRE = 100;
    public static final int MAX_DESCRIPCION = 500;

    public Estrategia {
        Objects.requireNonNull(id);
        Objects.requireNonNull(asignacionId);
        Objects.requireNonNull(clienteId);
        Objects.requireNonNull(estado);
        Objects.requireNonNull(creadaEn);
        nombre = nombreValido(nombre);
        descripcion = descripcionValida(descripcion);
    }

    public Estrategia conCambios(String nuevoNombre, String nuevaDescripcion, EstadoEstrategia nuevoEstado) {
        return new Estrategia(id, asignacionId, clienteId,
                nuevoNombre == null ? nombre : nuevoNombre,
                nuevaDescripcion == null ? descripcion : nuevaDescripcion,
                nuevoEstado == null ? estado : nuevoEstado, creadaEn);
    }

    private static String nombreValido(String valor) {
        String limpio = valor == null ? "" : valor.trim();
        if (limpio.isEmpty()) {
            throw new ValidacionException("nombre", "es obligatorio");
        }
        if (limpio.length() > MAX_NOMBRE) {
            throw new ValidacionException("nombre", "no puede superar " + MAX_NOMBRE + " caracteres");
        }
        return limpio;
    }

    private static String descripcionValida(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        String limpio = valor.trim();
        if (limpio.length() > MAX_DESCRIPCION) {
            throw new ValidacionException("descripcion", "no puede superar " + MAX_DESCRIPCION + " caracteres");
        }
        return limpio;
    }
}
