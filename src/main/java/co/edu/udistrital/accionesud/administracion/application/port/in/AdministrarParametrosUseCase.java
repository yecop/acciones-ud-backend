package co.edu.udistrital.accionesud.administracion.application.port.in;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudParametroSistema;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;

import java.util.List;
import java.util.UUID;

/** Lectura y actualización de los parámetros de negocio (escritura solo ADMIN). */
public interface AdministrarParametrosUseCase {

    List<ParametroSistema> listar();

    ParametroSistema actualizar(String clave, SolicitudParametroSistema solicitud, UUID actorId);
}
