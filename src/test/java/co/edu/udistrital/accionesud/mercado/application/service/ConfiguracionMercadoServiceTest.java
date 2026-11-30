package co.edu.udistrital.accionesud.mercado.application.service;

import co.edu.udistrital.accionesud.mercado.application.dto.ResultadoConfiguracionMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudFeriadoMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudHorarioMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudRestriccionMercado;
import co.edu.udistrital.accionesud.mercado.domain.exception.ConfiguracionMercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.exception.MercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ConfiguracionMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.catalogo.MercadoCatalogoAdapter;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class ConfiguracionMercadoServiceTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final Instant AHORA = Instant.parse("2026-01-05T16:00:00Z");
    private static final Instant INICIA = Instant.parse("2026-01-05T15:00:00Z");
    private static final Instant TERMINA = Instant.parse("2026-01-05T17:00:00Z");

    private MercadoCatalogoAdapter catalogo;
    private RepositorioFalso repositorio;
    private AuditoriaFalsa auditoria;
    private ConfiguracionMercadoService servicio;

    @BeforeEach
    void setUp() {
        catalogo = new MercadoCatalogoAdapter(new MercadosProperties());
        repositorio = new RepositorioFalso();
        auditoria = new AuditoriaFalsa();
        servicio = new ConfiguracionMercadoService(catalogo, repositorio,
                new TransaccionLocalAdapter(), registrador(auditoria));
    }

    private RegistradorAuditoria registrador(RegistroAuditoriaPort destino) {
        return new RegistradorAuditoria(destino, () -> "trace-scrum47",
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    private SolicitudHorarioMercado horario(String zona, String apertura, String cierre) {
        return new SolicitudHorarioMercado("NYSE", zona, apertura, cierre);
    }

    private SolicitudFeriadoMercado feriado(String fecha, String descripcion) {
        return new SolicitudFeriadoMercado("NYSE", fecha, descripcion);
    }

    private SolicitudRestriccionMercado restriccion(String inicia, String termina) {
        return new SolicitudRestriccionMercado("NYSE", "Mantenimiento", inicia, termina);
    }

    private List<String> campos(ValidacionException error) {
        return error.getErrores().stream().map(ValidacionException.ErrorCampo::campo).toList();
    }

    @Test
    @DisplayName("Actualiza horario y registra una auditoría")
    void actualizarHorarioPersisteYAudita() {
        ResultadoConfiguracionMercado resultado = servicio.actualizarHorario(
                horario("Europe/London", "08:00", "16:30"), ACTOR);

        assertThat(resultado.operacion()).isEqualTo("HORARIO_ACTUALIZADO");
        assertThat(repositorio.zona).isEqualTo("Europe/London");
        assertThat(repositorio.apertura).isEqualTo(LocalTime.of(8, 0));
        assertThat(repositorio.cierre).isEqualTo(LocalTime.of(16, 30));
        assertThat(auditoria.registros()).singleElement()
                .satisfies(registro -> {
                    assertThat(registro.accion()).isEqualTo("HORARIO_MERCADO_ACTUALIZADO");
                    assertThat(registro.actorId()).isEqualTo(ACTOR);
                    assertThat(registro.traceId()).isEqualTo("trace-scrum47");
                    assertThat(registro.detalle()).containsEntry("horaApertura", "08:00");
                });
    }

    @Test
    @DisplayName("El cambio de horario es visible en la siguiente consulta al catálogo")
    void cambioDeHorarioSeReflejaEnConsultaPosterior() {
        ConfiguracionMercadoService conCatalogoCompartido = new ConfiguracionMercadoService(
                catalogo, catalogo, new TransaccionLocalAdapter(), registrador(auditoria));

        conCatalogoCompartido.actualizarHorario(horario("Europe/London", "08:00", "16:30"), ACTOR);

        assertThat(catalogo.buscarPorCodigo(CodigoMercado.NYSE).orElseThrow().horario().apertura())
                .isEqualTo(LocalTime.of(8, 0));
    }

    @Test
    @DisplayName("Da de alta un feriado y lo audita")
    void agregarFeriadoPersisteYAudita() {
        ResultadoConfiguracionMercado resultado = servicio.agregarFeriado(
                feriado("2026-02-16", "Presidents Day"), ACTOR);

        assertThat(resultado.entidadId()).isEqualTo("2026-02-16");
        assertThat(repositorio.feriados).containsEntry(LocalDate.of(2026, 2, 16), "Presidents Day");
        assertThat(auditoria.registros()).singleElement()
                .extracting(RegistroAuditoria::accion).isEqualTo("FERIADO_MERCADO_ALTA");
    }

    @Test
    @DisplayName("Da de baja un feriado y lo audita")
    void eliminarFeriadoPersisteYAudita() {
        repositorio.feriados.put(LocalDate.of(2026, 2, 16), "Presidents Day");

        servicio.eliminarFeriado("NYSE", "2026-02-16", ACTOR);

        assertThat(repositorio.feriados).doesNotContainKey(LocalDate.of(2026, 2, 16));
        assertThat(auditoria.registros()).singleElement()
                .extracting(RegistroAuditoria::accion).isEqualTo("FERIADO_MERCADO_BAJA");
    }

    @Test
    @DisplayName("Da de alta una restricción activa con ventana y devuelve su id")
    void agregarRestriccionPersisteYAudita() {
        ResultadoConfiguracionMercado resultado = servicio.agregarRestriccion(
                restriccion(INICIA.toString(), TERMINA.toString()), ACTOR);

        UUID id = UUID.fromString(resultado.entidadId());
        RestriccionMercado guardada = repositorio.restricciones.get(id);
        assertThat(guardada).isNotNull();
        assertThat(guardada.motivo()).isEqualTo("Mantenimiento");
        assertThat(guardada.iniciaEn()).isEqualTo(INICIA);
        assertThat(guardada.terminaEn()).isEqualTo(TERMINA);
        assertThat(guardada.vigenteEn(INICIA)).isTrue();
        assertThat(guardada.vigenteEn(TERMINA)).isFalse();
        assertThat(auditoria.registros()).singleElement()
                .extracting(RegistroAuditoria::accion).isEqualTo("RESTRICCION_MERCADO_ALTA");
    }

    @Test
    @DisplayName("Da de baja una restricción y la deja de aplicar")
    void desactivarRestriccionPersisteYAudita() {
        ResultadoConfiguracionMercado alta = servicio.agregarRestriccion(
                restriccion(INICIA.toString(), TERMINA.toString()), ACTOR);

        servicio.desactivarRestriccion("NYSE", alta.entidadId(), ACTOR);

        assertThat(repositorio.restricciones).isEmpty();
        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion)
                .containsExactly("RESTRICCION_MERCADO_ALTA", "RESTRICCION_MERCADO_BAJA");
    }

    @Test
    @DisplayName("La baja de un feriado inexistente no se audita")
    void bajaDeFeriadoInexistenteSeRechaza() {
        ConfiguracionMercadoNoEncontradoException error = catchThrowableOfType(
                () -> servicio.eliminarFeriado("NYSE", "2026-02-16", ACTOR),
                ConfiguracionMercadoNoEncontradoException.class);

        assertThat(error).isNotNull();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("La baja de una restricción inexistente no se audita")
    void bajaDeRestriccionInexistenteSeRechaza() {
        ConfiguracionMercadoNoEncontradoException error = catchThrowableOfType(
                () -> servicio.desactivarRestriccion("NYSE", UUID.randomUUID().toString(), ACTOR),
                ConfiguracionMercadoNoEncontradoException.class);

        assertThat(error).isNotNull();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Rechaza una zona que no es IANA")
    void zonaIanaInvalidaSeRechaza() {
        ValidacionException error = catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("Marte/Ciudad", "09:00", "16:00"), ACTOR), ValidacionException.class);

        assertThat(campos(error)).contains("zonaHoraria");
        assertThat(repositorio.zona).isEqualTo("America/New_York");
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Rechaza offsets que no son nombres de zona IANA")
    void offsetNoEsZonaIanaSeRechaza() {
        ValidacionException error = catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("+05:00", "09:00", "16:00"), ACTOR), ValidacionException.class);

        assertThat(campos(error)).contains("zonaHoraria");
        assertThat(repositorio.zona).isEqualTo("America/New_York");
    }

    @Test
    @DisplayName("Rechaza un rango horario invertido")
    void rangoHorarioInvalidoSeRechaza() {
        ValidacionException error = catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("America/New_York", "16:00", "09:00"), ACTOR), ValidacionException.class);

        assertThat(campos(error)).contains("horaCierre");
        assertThat(repositorio.apertura).isEqualTo(LocalTime.of(9, 30));
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Rechaza horas mal formadas o ausentes")
    void formatoHorarioInvalidoSeRechaza() {
        assertThat(campos(catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("America/New_York", "25:00", "16:00"), ACTOR), ValidacionException.class)))
                .contains("horaApertura");
        assertThat(campos(catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("America/New_York", null, "16:00"), ACTOR), ValidacionException.class)))
                .contains("horaApertura");
        assertThat(campos(catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("America/New_York", "09:30:15", "16:00"), ACTOR), ValidacionException.class)))
                .contains("horaApertura");
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Rechaza fechas de feriado mal formadas")
    void fechaFeriadoInvalidaSeRechaza() {
        ValidacionException error = catchThrowableOfType(() -> servicio.agregarFeriado(
                feriado("2026-13-45", "Feriado"), ACTOR), ValidacionException.class);

        assertThat(campos(error)).contains("fecha");
        assertThat(repositorio.feriados).isEmpty();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Valida textos obligatorios y longitudes de la BD")
    void textosYLongitudesSeValidan() {
        servicio.agregarFeriado(feriado("2026-02-16", "  Presidents Day  "), ACTOR);
        assertThat(repositorio.feriados).containsEntry(LocalDate.of(2026, 2, 16), "Presidents Day");
        repositorio.feriados.clear();
        auditoria.registros().clear();

        assertThat(campos(catchThrowableOfType(() -> servicio.agregarFeriado(
                feriado("2026-02-16", "  "), ACTOR), ValidacionException.class)))
                .contains("descripcion");
        assertThat(campos(catchThrowableOfType(() -> servicio.agregarFeriado(
                feriado("2026-02-16", "x".repeat(121)), ACTOR), ValidacionException.class)))
                .contains("descripcion");
        assertThat(campos(catchThrowableOfType(() -> servicio.actualizarHorario(
                horario("x".repeat(41), "09:00", "16:00"), ACTOR), ValidacionException.class)))
                .contains("zonaHoraria");
        assertThat(repositorio.feriados).isEmpty();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Rechaza ventanas de restricción invertidas o mal formadas")
    void ventanaRestriccionInvalidaSeRechaza() {
        assertThat(campos(catchThrowableOfType(() -> servicio.agregarRestriccion(
                restriccion(TERMINA.toString(), INICIA.toString()), ACTOR), ValidacionException.class)))
                .contains("terminaEn");
        assertThat(campos(catchThrowableOfType(() -> servicio.agregarRestriccion(
                restriccion("ayer", TERMINA.toString()), ACTOR), ValidacionException.class)))
                .contains("iniciaEn");
        assertThat(campos(catchThrowableOfType(() -> servicio.agregarRestriccion(
                restriccion(INICIA.toString(), INICIA.toString()), ACTOR), ValidacionException.class)))
                .contains("terminaEn");
        assertThat(repositorio.restricciones).isEmpty();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Una restricción sin fin queda vigente hasta su baja")
    void restriccionSinFechaFinEsVigente() {
        ResultadoConfiguracionMercado resultado = servicio.agregarRestriccion(
                restriccion(INICIA.toString(), null), ACTOR);

        RestriccionMercado guardada = repositorio.restricciones.get(UUID.fromString(resultado.entidadId()));
        assertThat(guardada.terminaEn()).isNull();
        assertThat(guardada.vigenteEn(AHORA.plusSeconds(86_400))).isTrue();
    }

    @Test
    @DisplayName("Un mercado desconocido se rechaza sin escribir")
    void mercadoDesconocidoSeRechaza() {
        assertThat(catchThrowableOfType(() -> servicio.actualizarHorario(
                new SolicitudHorarioMercado("XNAS", "America/New_York", "09:00", "16:00"), ACTOR),
                MercadoNoEncontradoException.class)).isNotNull();
        assertThat(repositorio.zona).isEqualTo("America/New_York");
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Cada operación exitosa genera una auditoría")
    void cadaEscrituraAuditaUnaVez() {
        servicio.actualizarHorario(horario("Europe/London", "08:00", "16:30"), ACTOR);
        servicio.agregarFeriado(feriado("2026-02-16", "Presidents Day"), ACTOR);
        servicio.eliminarFeriado("NYSE", "2026-02-16", ACTOR);
        ResultadoConfiguracionMercado alta = servicio.agregarRestriccion(
                restriccion(INICIA.toString(), TERMINA.toString()), ACTOR);
        servicio.desactivarRestriccion("NYSE", alta.entidadId(), ACTOR);

        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion).containsExactly(
                "HORARIO_MERCADO_ACTUALIZADO", "FERIADO_MERCADO_ALTA", "FERIADO_MERCADO_BAJA",
                "RESTRICCION_MERCADO_ALTA", "RESTRICCION_MERCADO_BAJA");
        assertThat(auditoria.registros()).allSatisfy(registro -> {
            assertThat(registro.actorId()).isEqualTo(ACTOR);
            assertThat(registro.traceId()).isEqualTo("trace-scrum47");
        });
    }

    @Test
    @DisplayName("Si falla la auditoría se deshace la escritura")
    void falloDeAuditoriaDeshaceElCambio() {
        auditoria.fallar = true;
        TransaccionPort conRollback = new TransaccionPort() {
            @Override
            public <T> T enTransaccion(Supplier<T> trabajo) {
                RepositorioFalso.Estado estado = repositorio.capturar();
                try {
                    return trabajo.get();
                } catch (RuntimeException ex) {
                    repositorio.restaurar(estado);
                    throw ex;
                }
            }
        };
        ConfiguracionMercadoService servicioConRollback = new ConfiguracionMercadoService(
                catalogo, repositorio, conRollback, registrador(auditoria));

        assertThat(catchThrowableOfType(() -> servicioConRollback.actualizarHorario(
                horario("Europe/London", "08:00", "16:30"), ACTOR), IllegalStateException.class))
                .isNotNull();
        assertThat(repositorio.zona).isEqualTo("America/New_York");
        assertThat(repositorio.apertura).isEqualTo(LocalTime.of(9, 30));
    }

    private static final class AuditoriaFalsa implements RegistroAuditoriaPort {
        private final List<RegistroAuditoria> registros = new ArrayList<>();
        private boolean fallar;

        private List<RegistroAuditoria> registros() {
            return registros;
        }

        @Override
        public void registrar(RegistroAuditoria registro) {
            if (fallar) {
                throw new IllegalStateException("Falló la auditoría");
            }
            registros.add(registro);
        }
    }

    private static final class RepositorioFalso implements ConfiguracionMercadoRepositoryPort {
        private String zona = "America/New_York";
        private LocalTime apertura = LocalTime.of(9, 30);
        private LocalTime cierre = LocalTime.of(16, 0);
        private final Map<LocalDate, String> feriados = new LinkedHashMap<>();
        private final Map<UUID, RestriccionMercado> restricciones = new LinkedHashMap<>();

        @Override
        public void actualizarHorario(CodigoMercado codigo, String zonaHoraria,
                                      LocalTime nuevaApertura, LocalTime nuevoCierre) {
            zona = zonaHoraria;
            apertura = nuevaApertura;
            cierre = nuevoCierre;
        }

        @Override
        public void agregarFeriado(CodigoMercado codigo, LocalDate fecha, String descripcion) {
            feriados.put(fecha, descripcion);
        }

        @Override
        public boolean eliminarFeriado(CodigoMercado codigo, LocalDate fecha) {
            return feriados.remove(fecha) != null;
        }

        @Override
        public UUID agregarRestriccion(CodigoMercado codigo, String motivo,
                                       Instant iniciaEn, Instant terminaEn) {
            RestriccionMercado restriccion = RestriccionMercado.nueva(iniciaEn, terminaEn, motivo);
            restricciones.put(restriccion.id(), restriccion);
            return restriccion.id();
        }

        @Override
        public boolean desactivarRestriccion(CodigoMercado codigo, UUID id) {
            return restricciones.remove(id) != null;
        }

        private Estado capturar() {
            return new Estado(zona, apertura, cierre,
                    new LinkedHashMap<>(feriados), new LinkedHashMap<>(restricciones));
        }

        private void restaurar(Estado estado) {
            zona = estado.zona();
            apertura = estado.apertura();
            cierre = estado.cierre();
            feriados.clear();
            feriados.putAll(estado.feriados());
            restricciones.clear();
            restricciones.putAll(estado.restricciones());
        }

        private record Estado(String zona, LocalTime apertura, LocalTime cierre,
                              Map<LocalDate, String> feriados,
                              Map<UUID, RestriccionMercado> restricciones) {
        }
    }
}
