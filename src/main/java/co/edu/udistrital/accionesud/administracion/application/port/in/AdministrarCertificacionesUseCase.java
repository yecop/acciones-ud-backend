package co.edu.udistrital.accionesud.administracion.application.port.in;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudCertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;

import java.util.List;
import java.util.UUID;

/** Aprobación y actualización de certificaciones de comisionistas (solo ADMIN). */
public interface AdministrarCertificacionesUseCase {

    List<CertificacionComisionista> listarComisionistas();

    CertificacionComisionista aprobar(UUID usuarioId, SolicitudCertificacionComisionista solicitud, UUID actorId);
}
