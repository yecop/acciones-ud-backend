package co.edu.udistrital.accionesud.shared.infrastructure.observability;

import co.edu.udistrital.accionesud.cuenta.domain.exception.PasarelaNoDisponibleException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SafeExceptionDiagnosticsTest {
    @Test
    void errorInternoIncluyeTipoYFramesLimitadosPeroNoMensajeNiCausa() {
        IllegalStateException error = new IllegalStateException("mensaje interno canario",
                new IllegalArgumentException("causa privada"));

        String diagnostic = SafeExceptionDiagnostics.forLog(error);

        assertThat(diagnostic).contains("errorType=java.lang.IllegalStateException", "stackFrames=[")
                .doesNotContain("mensaje interno canario", "causa privada");
    }

    @Test
    void falloDeProveedorSoloIncluyeElTipoDeExcepcionProveedor() {
        PasarelaNoDisponibleException error = new PasarelaNoDisponibleException("provider canario",
                new IllegalStateException("cause canario"));

        String diagnostic = SafeExceptionDiagnostics.forLog(error);

        assertThat(diagnostic).isEqualTo("errorType=co.edu.udistrital.accionesud.cuenta.domain.exception.PasarelaNoDisponibleException")
                .doesNotContain("provider canario", "cause canario", "stackFrames=[");
    }
}
