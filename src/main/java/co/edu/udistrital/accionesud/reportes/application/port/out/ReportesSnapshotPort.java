package co.edu.udistrital.accionesud.reportes.application.port.out;

import java.util.function.Supplier;

/** Ejecuta autorización y lecturas del reporte en un mismo snapshot PostgreSQL. */
public interface ReportesSnapshotPort {
    <T> T repetir(Supplier<T> trabajo);
}
