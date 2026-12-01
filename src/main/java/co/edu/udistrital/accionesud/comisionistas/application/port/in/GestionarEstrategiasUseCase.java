package co.edu.udistrital.accionesud.comisionistas.application.port.in;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;

import java.util.UUID;

/** Estrategias que el comisionista guarda para cada cliente (SCRUM-52). */
public interface GestionarEstrategiasUseCase {

    /** {@code clienteId} y {@code estado} son filtros opcionales. */
    Pagina<Estrategia> listar(UUID comisionistaId, UUID clienteId, EstadoEstrategia estado, int pagina, int tamano);

    Estrategia crear(UUID comisionistaId, UUID clienteId, String nombre, String descripcion);

    /** Los valores nulos no cambian. */
    Estrategia actualizar(UUID comisionistaId, UUID estrategiaId, String nombre, String descripcion,
                          EstadoEstrategia estado);
}
