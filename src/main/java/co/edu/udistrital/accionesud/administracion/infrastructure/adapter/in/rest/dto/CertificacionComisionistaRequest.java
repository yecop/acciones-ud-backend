package co.edu.udistrital.accionesud.administracion.infrastructure.adapter.in.rest.dto;

/** Datos de la certificación enviados por el administrador. */
public record CertificacionComisionistaRequest(
        String numeroLicencia,
        String entidadCertificadora,
        String certificadoDesde,
        String certificadoHasta,
        Boolean activo) {
}
