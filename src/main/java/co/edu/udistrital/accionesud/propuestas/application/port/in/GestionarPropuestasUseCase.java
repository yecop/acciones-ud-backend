package co.edu.udistrital.accionesud.propuestas.application.port.in;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.propuestas.application.dto.DetallePropuesta;
import co.edu.udistrital.accionesud.propuestas.application.dto.NuevaPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.EstadoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.Propuesta;

import java.util.UUID;

/**
 * Ciclo de vida de las propuestas (SCRUM-53): el comisionista crea, el cliente aprueba o rechaza y
 * el comisionista firma, lo que crea las órdenes del cliente. Lo ajeno responde 404.
 */
public interface GestionarPropuestasUseCase {

    Pagina<Propuesta> listarDeInversionista(UUID inversionistaId, EstadoPropuesta estado, int pagina, int tamano);

    /** Solo propuestas de relaciones vigentes del comisionista. */
    Pagina<Propuesta> listarDeComisionista(UUID comisionistaId, UUID clienteId, EstadoPropuesta estado,
                                           int pagina, int tamano);

    DetallePropuesta obtenerComoInversionista(UUID inversionistaId, UUID propuestaId);

    DetallePropuesta obtenerComoComisionista(UUID comisionistaId, UUID propuestaId);

    DetallePropuesta crear(UUID comisionistaId, NuevaPropuesta solicitud);

    DetallePropuesta aprobar(UUID inversionistaId, UUID propuestaId);

    DetallePropuesta rechazar(UUID inversionistaId, UUID propuestaId, String motivo);

    /** Crea las órdenes del cliente. Repetir la firma devuelve la misma propuesta sin crear otras. */
    DetallePropuesta firmar(UUID comisionistaId, UUID propuestaId);
}
