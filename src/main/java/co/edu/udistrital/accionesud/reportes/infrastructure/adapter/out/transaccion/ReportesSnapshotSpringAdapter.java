package co.edu.udistrital.accionesud.reportes.infrastructure.adapter.out.transaccion;

import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesSnapshotPort;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Supplier;

/** Snapshot consistente de lectura para todo el reporte y su autorización. */
public class ReportesSnapshotSpringAdapter implements ReportesSnapshotPort {
    private final TransactionTemplate plantilla;

    public ReportesSnapshotSpringAdapter(org.springframework.transaction.PlatformTransactionManager gestor) {
        Objects.requireNonNull(gestor);
        this.plantilla = new TransactionTemplate(gestor);
        this.plantilla.setReadOnly(true);
        this.plantilla.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public <T> T repetir(Supplier<T> trabajo) {
        return plantilla.execute(status -> trabajo.get());
    }
}
