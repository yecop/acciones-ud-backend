package co.edu.udistrital.accionesud.propuestas.application.port.in;

/** Marca VENCIDA las propuestas vigentes cuya fecha de vencimiento ya pasó. */
public interface VencerPropuestasUseCase {

    /** @return cuántas propuestas se vencieron en esta pasada. */
    int vencer(int maximo);
}
