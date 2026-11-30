package co.edu.udistrital.accionesud.mercado.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Restricciones administradas por ventana temporal y su interacción con zonas IANA/DST. */
class MercadoRestriccionesTest {

    private static final ZoneId NY = ZoneId.of("America/New_York");
    private static final Instant INSTANTE =
            ZonedDateTime.of(2026, 1, 5, 11, 0, 0, 0, NY).toInstant(); // lunes 16:00Z
    private static final Instant INICIA = Instant.parse("2026-01-05T15:00:00Z");
    private static final Instant TERMINA = Instant.parse("2026-01-05T17:00:00Z");

    private Mercado nyse(RestriccionMercado... restricciones) {
        return Mercado.conDiasHabilesEstandar(CodigoMercado.NYSE, "New York Stock Exchange", NY,
                HorarioOperacion.de(LocalTime.of(9, 30), LocalTime.of(16, 0)),
                CalendarioFeriados.vacio(), List.of(restricciones));
    }

    private RestriccionMercado restriccion(Instant inicia, Instant termina) {
        return new RestriccionMercado(UUID.randomUUID(), inicia, termina, "Mantenimiento programado");
    }

    @Test
    void restriccionVigenteCierraElMercadoYAnunciaElFinDeLaVentana() {
        EstadoMercadoSnapshot estado = nyse(restriccion(INICIA, TERMINA)).evaluarEstado(INSTANTE);

        assertThat(estado.abierto()).isFalse();
        assertThat(estado.restricciones()).extracting(Restriccion::codigo)
                .containsExactly("RESTRICCION_MERCADO");
        assertThat(estado.proximaApertura()).contains(TERMINA);
    }

    @Test
    void restriccionVigenteCierraElMercadoConOverrideDelProveedor() {
        EstadoMercadoSnapshot estado = nyse(restriccion(INICIA, TERMINA))
                .evaluarEstado(INSTANTE, Boolean.TRUE);

        assertThat(estado.abierto()).isFalse();
        assertThat(estado.restricciones()).extracting(Restriccion::codigo)
                .containsExactly("RESTRICCION_MERCADO")
                .doesNotContain("ESTADO_REPORTADO");
    }

    @Test
    void restriccionFueraDeVentanaNoAfectaElEstado() {
        EstadoMercadoSnapshot futura = nyse(restriccion(TERMINA, TERMINA.plusSeconds(3600)))
                .evaluarEstado(INSTANTE);
        assertThat(futura.abierto()).isTrue();
        assertThat(futura.restricciones()).isEmpty();

        // La ventana es semiabierta: en termina_en la restricción ya no está vigente.
        EstadoMercadoSnapshot enElLimite = nyse(restriccion(INICIA, INSTANTE))
                .evaluarEstado(INSTANTE);
        assertThat(enElLimite.abierto()).isTrue();
        assertThat(enElLimite.restricciones()).isEmpty();
    }

    @Test
    void restriccionSinFinNoAnunciaApertura() {
        EstadoMercadoSnapshot estado = nyse(restriccion(INICIA, null)).evaluarEstado(INSTANTE);

        assertThat(estado.abierto()).isFalse();
        assertThat(estado.restricciones()).extracting(Restriccion::codigo)
                .contains("RESTRICCION_MERCADO");
        assertThat(estado.proximaApertura()).isEmpty();
    }

    @Test
    void restriccionesSolapadasAnuncianElUltimoFin() {
        Instant finTardia = Instant.parse("2026-01-05T18:00:00Z");
        EstadoMercadoSnapshot estado = nyse(
                restriccion(INICIA, TERMINA),
                restriccion(Instant.parse("2026-01-05T16:00:00Z"), finTardia))
                .evaluarEstado(INSTANTE);

        assertThat(estado.abierto()).isFalse();
        assertThat(estado.proximaApertura()).contains(finTardia);
    }

    @Test
    void restriccionSinFinPrevaleceSobreOtraConFin() {
        EstadoMercadoSnapshot estado = nyse(
                restriccion(INICIA, TERMINA),
                restriccion(Instant.parse("2026-01-05T16:00:00Z"), null))
                .evaluarEstado(INSTANTE);

        assertThat(estado.abierto()).isFalse();
        assertThat(estado.proximaApertura()).isEmpty();
    }

    @Test
    void feriadoDeLaBdCierraElMercadoInclusoConOverrideDelProveedor() {
        CalendarioFeriados feriados = CalendarioFeriados.builder()
                .agregarFeriado(CodigoMercado.NYSE, java.time.LocalDate.of(2026, 1, 5), "Feriado")
                .construir();
        Mercado mercado = Mercado.conDiasHabilesEstandar(CodigoMercado.NYSE,
                "New York Stock Exchange", NY,
                HorarioOperacion.de(LocalTime.of(9, 30), LocalTime.of(16, 0)), feriados);

        EstadoMercadoSnapshot estado = mercado.evaluarEstado(INSTANTE, Boolean.TRUE);

        assertThat(estado.abierto()).isFalse();
        assertThat(estado.restricciones()).extracting(Restriccion::codigo)
                .containsExactly("FERIADO")
                .doesNotContain("ESTADO_REPORTADO");
    }

    @Test
    void tiempoRestanteSesionRespetaLaRestriccion() {
        assertThat(nyse().tiempoRestanteSesion(INSTANTE)).isPresent();
        assertThat(nyse(restriccion(INICIA, TERMINA)).tiempoRestanteSesion(INSTANTE)).isEmpty();
    }

    @Test
    void zonaIanaValidaSeAceptaYRespetaDst() {
        Mercado mercado = nyse();
        Instant antesDeDst = Instant.parse("2026-03-06T14:30:00Z");
        Instant despuesDeDst = Instant.parse("2026-03-13T13:30:00Z");

        EstadoMercadoSnapshot invierno = mercado.evaluarEstado(antesDeDst);
        EstadoMercadoSnapshot verano = mercado.evaluarEstado(despuesDeDst);

        assertThat(invierno.abierto()).isTrue();
        assertThat(verano.abierto()).isTrue();
        assertThat(invierno.horaConsulta().toLocalTime()).isEqualTo(LocalTime.of(9, 30));
        assertThat(verano.horaConsulta().toLocalTime()).isEqualTo(LocalTime.of(9, 30));
        assertThat(invierno.horaConsulta().getZone()).isEqualTo(NY);
        assertThat(verano.horaConsulta().getZone()).isEqualTo(NY);
    }
}
