package co.edu.udistrital.accionesud.comisionistas.domain.model;

/** Las estrategias no se borran: se archivan. */
public enum EstadoEstrategia {
    ACTIVA,
    ARCHIVADA;

    public static EstadoEstrategia desdeActiva(boolean activa) {
        return activa ? ACTIVA : ARCHIVADA;
    }

    public boolean activa() {
        return this == ACTIVA;
    }
}
