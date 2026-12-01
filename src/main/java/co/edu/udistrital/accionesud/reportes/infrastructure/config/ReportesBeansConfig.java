package co.edu.udistrital.accionesud.reportes.infrastructure.config;

import co.edu.udistrital.accionesud.reportes.application.port.in.ConsultarReportesUseCase;
import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesRepositoryPort;
import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesSnapshotPort;
import co.edu.udistrital.accionesud.reportes.application.service.ReportesService;
import co.edu.udistrital.accionesud.reportes.infrastructure.adapter.out.persistence.ReportesJdbcAdapter;
import co.edu.udistrital.accionesud.reportes.infrastructure.adapter.out.transaccion.ReportesSnapshotSpringAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@Profile("!test")
public class ReportesBeansConfig {
    @Bean
    public ReportesRepositoryPort reportesRepositoryPort(JdbcTemplate jdbc) {
        return new ReportesJdbcAdapter(jdbc);
    }

    @Bean
    public ReportesSnapshotPort reportesSnapshotPort(PlatformTransactionManager transactionManager) {
        return new ReportesSnapshotSpringAdapter(transactionManager);
    }

    @Bean
    public ConsultarReportesUseCase consultarReportesUseCase(ReportesRepositoryPort repository,
            ReportesSnapshotPort snapshot, AccesoComisionistaPort acceso) {
        return new ReportesService(repository, snapshot, acceso);
    }
}
