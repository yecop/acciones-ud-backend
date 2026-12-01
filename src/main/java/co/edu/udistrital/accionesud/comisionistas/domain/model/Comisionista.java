package co.edu.udistrital.accionesud.comisionistas.domain.model;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Comisionista certificado (SCRUM-52).
 *
 * @param activo {@code true} si el registro de comisionista y el usuario están activos.
 */
public record Comisionista(UUID id, String nombre, String numeroLicencia, String entidadCertificadora,
                           LocalDate certificadoDesde, LocalDate certificadoHasta, boolean activo) {

    public Comisionista {
        Objects.requireNonNull(id);
        Objects.requireNonNull(nombre);
        Objects.requireNonNull(certificadoDesde);
    }

    /** Solo se asignan comisionistas activos con la certificación vigente en {@code fecha}. */
    public boolean habilitadoEn(LocalDate fecha) {
        return activo && !certificadoDesde.isAfter(fecha)
                && (certificadoHasta == null || !certificadoHasta.isBefore(fecha));
    }
}
