package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota;

import co.edu.udistrital.accionesud.mercado.domain.port.out.RegistroConsumoCuotaPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota.LimitadorCuotaTokenBucketAdapter.Limite;
import co.edu.udistrital.accionesud.mercado.support.RelojControlable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La cuota mensual (Marketstack: 100/mes, tope de diseño 60 %) debe conservarse entre reinicios:
 * recrear el limitador con el mismo registro NO debe devolver la cuota ya gastada en el periodo.
 */
@DisplayName("LimitadorCuotaTokenBucketAdapter - cuota mensual persistente")
class LimitadorCuotaPersistenteTest {

    private static final int TOPE_MENSUAL = 60; // 60 % de 100

    private RelojControlable reloj;
    private RegistroConsumoCuotaPort registro;

    @BeforeEach
    void preparar() {
        reloj = new RelojControlable(Instant.parse("2026-12-01T09:00:00Z"));
        registro = new InMemoryRegistroConsumoCuotaAdapter();
    }

    private LimitadorCuotaTokenBucketAdapter crearLimitador() {
        return new LimitadorCuotaTokenBucketAdapter("MARKETSTACK",
                List.of(Limite.porMinuto(1), Limite.porMes(100)), 60, reloj, registro);
    }

    /** Consume {@code n} llamadas, una por minuto para respetar el tope por minuto. */
    private int consumir(LimitadorCuotaTokenBucketAdapter limitador, int intentos) {
        int concedidas = 0;
        for (int i = 0; i < intentos; i++) {
            if (limitador.intentarConsumir()) {
                concedidas++;
            }
            reloj.avanzar(Duration.ofMinutes(1));
        }
        return concedidas;
    }

    @Test
    @DisplayName("el límite mensual no se restablece al recrear el limitador (reinicio)")
    void noSeRestableceAlRecrearElLimitador() {
        assertThat(consumir(crearLimitador(), 100)).isEqualTo(TOPE_MENSUAL);

        // "Reinicio" de la aplicación: nuevo limitador, mismo registro persistente.
        LimitadorCuotaTokenBucketAdapter trasReinicio = crearLimitador();

        assertThat(trasReinicio.intentarConsumir()).isFalse();
        assertThat(trasReinicio.estadisticas().llamadasRechazadas()).isEqualTo(1);
    }

    @Test
    @DisplayName("tras el reinicio solo queda la cuota restante del periodo")
    void trasReinicioSoloQuedaLaCuotaRestante() {
        assertThat(consumir(crearLimitador(), 45)).isEqualTo(45);

        assertThat(consumir(crearLimitador(), 100)).isEqualTo(TOPE_MENSUAL - 45);
    }

    @Test
    @DisplayName("la cuota se recupera cuando las llamadas salen de la ventana mensual")
    void seRecuperaAlSalirDeLaVentana() {
        consumir(crearLimitador(), TOPE_MENSUAL);

        reloj.avanzar(Duration.ofDays(31));

        assertThat(crearLimitador().intentarConsumir()).isTrue();
    }

    @Test
    @DisplayName("sin registro persistente el reinicio sí devolvería la cuota (caso de control)")
    void sinRegistroElReinicioRestableceLaCuota() {
        registro = null;
        consumir(crearLimitador(), TOPE_MENSUAL);

        assertThat(crearLimitador().intentarConsumir()).isTrue();
    }

    @Test
    @DisplayName("el límite por minuto no se persiste")
    void elLimitePorMinutoNoSePersiste() {
        crearLimitador().intentarConsumir();

        assertThat(registro.llamadasDesde("MARKETSTACK", Duration.ofMinutes(1), Instant.MIN)).isEmpty();
        assertThat(registro.llamadasDesde("MARKETSTACK", Duration.ofDays(31), Instant.MIN)).hasSize(1);
    }
}
