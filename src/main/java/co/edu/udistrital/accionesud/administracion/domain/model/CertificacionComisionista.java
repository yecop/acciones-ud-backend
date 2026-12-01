package co.edu.udistrital.accionesud.administracion.domain.model;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** Certificación de un comisionista y su vigencia. */
public record CertificacionComisionista(
        UUID usuarioId,
        String numeroLicencia,
        String entidadCertificadora,
        LocalDate certificadoDesde,
        LocalDate certificadoHasta,
        boolean activo) {

    public CertificacionComisionista {
        Objects.requireNonNull(usuarioId, "El usuario del comisionista es obligatorio");
        Objects.requireNonNull(numeroLicencia, "El número de licencia es obligatorio");
        Objects.requireNonNull(entidadCertificadora, "La entidad certificadora es obligatoria");
        Objects.requireNonNull(certificadoDesde, "La fecha de inicio de la certificación es obligatoria");
        if (certificadoHasta != null && certificadoHasta.isBefore(certificadoDesde)) {
            throw new IllegalArgumentException("La certificación no puede vencer antes de iniciar");
        }
    }

    /** Activo, con el usuario vigente y dentro del periodo certificado. */
    public boolean habilitadoEn(LocalDate fecha) {
        return activo
                && !certificadoDesde.isAfter(fecha)
                && (certificadoHasta == null || !certificadoHasta.isBefore(fecha));
    }
}
