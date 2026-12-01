package co.edu.udistrital.accionesud.propuestas.application.port.out;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.propuestas.domain.model.EstadoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.EventoPropuesta;
import co.edu.udistrital.accionesud.propuestas.domain.model.Propuesta;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de propuestas, sus órdenes y su historial (V14 y V21). */
public interface PropuestasRepositoryPort {

    /** Relación vigente entre el comisionista y el cliente. */
    Optional<UUID> asignacionVigente(UUID comisionistaId, UUID clienteId);

    /** {@code true} si la estrategia está activa y pertenece a esa relación. */
    boolean estrategiaActivaDe(UUID asignacionId, UUID estrategiaId);

    boolean existeAccion(String ticker);

    /** Inserta la propuesta con sus órdenes. */
    void guardar(Propuesta propuesta);

    void registrarEvento(UUID propuestaId, EventoPropuesta evento);

    Optional<Propuesta> buscar(UUID propuestaId);

    /** Igual que {@link #buscar} pero bloquea la fila hasta el fin de la transacción. */
    Optional<Propuesta> bloquear(UUID propuestaId);

    void cambiarEstado(UUID propuestaId, EstadoPropuesta estado, String motivoRechazo, Instant en);

    void asignarOrden(UUID itemId, UUID ordenId);

    List<EventoPropuesta> historial(UUID propuestaId);

    /** {@code estado} filtra por el estado efectivo (una vigente vencida cuenta como VENCIDA). */
    Pagina<Propuesta> deInversionista(UUID inversionistaId, EstadoPropuesta estado, Instant ahora,
                                      int pagina, int tamano);

    Pagina<Propuesta> deComisionista(UUID comisionistaId, UUID clienteId, EstadoPropuesta estado, Instant ahora,
                                     int pagina, int tamano);

    /** Bloquea (saltando las ya bloqueadas) hasta {@code limite} propuestas vigentes vencidas. */
    List<UUID> bloquearVencidas(Instant ahora, int limite);
}
