package co.edu.udistrital.accionesud.administracion.application.dto;

/** Datos de la certificación que un administrador aprueba o actualiza. */
public record SolicitudCertificacionComisionista(
        String numeroLicencia,
        String entidadCertificadora,
        String certificadoDesde,
        String certificadoHasta,
        Boolean activo) {
}
