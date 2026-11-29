package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionLiquidada;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.ordenes.domain.service.CalculadoraComision;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** SCRUM-45: cálculo, reparto, idempotencia y trazabilidad de la liquidación de comisiones. */
class LiquidarComisionServiceTest {

    private static final Instant INSTANTE = Instant.parse("2026-11-29T10:15:30Z");
    private static final Clock RELOJ = Clock.fixed(INSTANTE, ZoneOffset.UTC);
    private static final String TRAZA = "0f1e2d3c-4b5a-4968-8776-655443322110";
    private static final UUID TRANSACCION = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ORDEN = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID INVERSIONISTA = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID COMISIONISTA = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID ACTOR = UUID.fromString("55555555-5555-4555-8555-555555555555");

    private final ComisionLiquidacionEnMemoriaAdapter repositorio =
            new ComisionLiquidacionEnMemoriaAdapter();
    private final AuditoriaEnMemoriaAdapter auditoria = new AuditoriaEnMemoriaAdapter();
    private final ParametrosFalsos parametros = new ParametrosFalsos();
    private final ComisionistasFalsos comisionistas = new ComisionistasFalsos();
    private final Trazas trazas = new Trazas();

    @BeforeEach
    void registrarTransaccion() {
        repositorio.registrarTransaccion(TRANSACCION, ORDEN);
    }

    @Test
    void sinComisionistaTodaLaComisionEsParaLaPlataforma() {
        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.montoTotal()).isEqualByComparingTo("20.00");
        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("20.00");
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("0.00");
        assertThat(resultado.comisionistaId()).isNull();
        assertThat(resultado.nueva()).isTrue();
        assertThat(repositorio.buscarPorTransaccion(TRANSACCION)).isPresent();
    }

    @Test
    void conComisionistaReparteSegunParametro() {
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("12.00");
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("8.00");
        assertThat(resultado.comisionistaId()).isEqualTo(COMISIONISTA);
        assertThat(resultado.montoTotal()).isEqualByComparingTo("20.00");
    }

    @Test
    void importesSumanElTotalConResiduo() {
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(1, "875.50"));

        assertThat(resultado.montoTotal()).isEqualByComparingTo("17.51");
        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("10.51");
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("7.00");
        assertThat(resultado.montoPlataforma().add(resultado.montoComisionista()))
                .isEqualByComparingTo(resultado.montoTotal());
    }

    @Test
    void segundaLiquidacionNoCreaOtraComisionNiOtraAuditoria() {
        LiquidarComisionService servicio = servicio();

        ResultadoLiquidacionComision primero = servicio.liquidar(solicitud(10, "100"));
        ResultadoLiquidacionComision segundo = servicio.liquidar(solicitud(10, "100"));

        assertThat(segundo).usingRecursiveComparison().ignoringFields("nueva").isEqualTo(primero);
        assertThat(segundo.nueva()).isFalse();
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isEqualTo(1);
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void dosHilosConcurrentesSoloUnaComision() throws Exception {
        LiquidarComisionService servicio = servicio();
        CountDownLatch inicio = new CountDownLatch(1);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try {
            List<Future<ResultadoLiquidacionComision>> resultados = IntStream.range(0, 2)
                    .mapToObj(i -> hilos.submit(() -> {
                        inicio.await();
                        return servicio.liquidar(solicitud(10, "100"));
                    }))
                    .toList();
            inicio.countDown();
            ResultadoLiquidacionComision uno = resultados.get(0).get();
            ResultadoLiquidacionComision dos = resultados.get(1).get();
            assertThat(uno.montoTotal()).isEqualByComparingTo(dos.montoTotal());
            assertThat(uno.traceId()).isEqualTo(dos.traceId());
            assertThat(uno.liquidadaEn()).isEqualTo(dos.liquidadaEn());
        } finally {
            hilos.shutdownNow();
        }
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isEqualTo(1);
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void reintentoConservaTraceIdYLiquidadaEn() {
        LiquidarComisionService primero = servicio(RELOJ, trazas);
        primero.liquidar(solicitud(10, "100"));

        trazas.trace = "otro-trace-de-la-peticion";
        ResultadoLiquidacionComision repetido = servicio(
                Clock.fixed(INSTANTE.plusSeconds(3600), ZoneOffset.UTC), trazas)
                .liquidar(solicitud(10, "100"));

        assertThat(repetido.traceId()).isEqualTo(TRAZA);
        assertThat(repetido.liquidadaEn()).isEqualTo(INSTANTE);
        assertThat(repetido.nueva()).isFalse();
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void transaccionInexistenteSeRechazaSinPersistirNiAuditar() {
        SolicitudLiquidacionComision huérfana = new SolicitudLiquidacionComision(
                UUID.randomUUID(), ORDEN, INVERSIONISTA, 10, BigDecimal.TEN, LadoOrden.COMPRA,
                INSTANTE, false, ACTOR);

        ValidacionException error = catchThrowableOfType(
                () -> servicio().liquidar(huérfana), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("transaccion");
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    void transaccionSimuladaEnBaseSeRechazaAunqueElLlamadorDigaLoContrario() {
        repositorio.registrarTransaccionSimulada(TRANSACCION, ORDEN);

        ValidacionException error = catchThrowableOfType(
                () -> servicio().liquidar(solicitud(10, "100")), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("transaccion");
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isZero();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    void ordenDistintaALaDeLaTransaccionSeRechaza() {
        SolicitudLiquidacionComision inconsistente = new SolicitudLiquidacionComision(
                TRANSACCION, UUID.randomUUID(), INVERSIONISTA, 10, BigDecimal.TEN, LadoOrden.COMPRA,
                INSTANTE, false, ACTOR);

        ValidacionException error = catchThrowableOfType(
                () -> servicio().liquidar(inconsistente), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("transaccion");
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isZero();
    }

    @Test
    void ejecucionSimuladaNoGeneraComision() {
        SolicitudLiquidacionComision simulada = new SolicitudLiquidacionComision(
                TRANSACCION, ORDEN, INVERSIONISTA, 10, BigDecimal.TEN, LadoOrden.COMPRA,
                INSTANTE, true, ACTOR);

        ValidacionException error = catchThrowableOfType(
                () -> servicio().liquidar(simulada), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("transaccion");
        assertThat(comisionistas.consultados()).isEmpty();
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isZero();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    void comisionistaVigenteSeResuelveDesdeElPuerto() {
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.comisionistaId()).isEqualTo(COMISIONISTA);
        assertThat(comisionistas.consultados()).containsExactly(INVERSIONISTA);
    }

    @Test
    void sinInversionistaNoSeConsultaElPuerto() {
        SolicitudLiquidacionComision sinInversionista = new SolicitudLiquidacionComision(
                TRANSACCION, ORDEN, null, 10, BigDecimal.TEN, LadoOrden.COMPRA, INSTANTE, false, ACTOR);

        ResultadoLiquidacionComision resultado = servicio().liquidar(sinInversionista);

        assertThat(resultado.comisionistaId()).isNull();
        assertThat(comisionistas.consultados()).isEmpty();
    }

    @Test
    void detalleDeAuditoriaConservaImportesYComisionista() {
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        servicio().liquidar(solicitud(10, "100"));

        assertThat(auditoria.registros()).singleElement().satisfies(registro -> {
            assertThat(registro.accion()).isEqualTo("LIQUIDACION_COMISION");
            assertThat(registro.detalle())
                    .containsEntry("transaccionId", TRANSACCION.toString())
                    .containsEntry("ordenId", ORDEN.toString())
                    .containsEntry("porcentaje", "2.00")
                    .containsEntry("montoTotal", "20.00")
                    .containsEntry("montoPlataforma", "12.00")
                    .containsEntry("montoComisionista", "8.00")
                    .containsEntry("comisionistaId", COMISIONISTA.toString())
                    .containsEntry("traceId", TRAZA);
        });
    }

    @Test
    void redondeoMonetarioUsaDosDecimales() {
        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(1, "175.005"));

        assertThat(resultado.montoTotal()).isEqualByComparingTo("3.50");
        assertThat(resultado.montoTotal().scale()).isEqualTo(2);
        assertThat(resultado.montoPlataforma().scale()).isEqualTo(2);
        assertThat(resultado.montoComisionista().scale()).isEqualTo(2);
    }

    @Test
    void horaDeLiquidacionVieneDelReloj() {
        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.liquidadaEn()).isEqualTo(INSTANTE);
        assertThat(repositorio.buscarPorTransaccion(TRANSACCION).orElseThrow().liquidadaEn())
                .isEqualTo(INSTANTE);
    }

    @Test
    void traceIdSeGuardaEnLaComision() {
        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.traceId()).isEqualTo(TRAZA);
        assertThat(repositorio.buscarPorTransaccion(TRANSACCION).orElseThrow().traceId())
                .isEqualTo(TRAZA);
    }

    @Test
    void parametrosAusentesUsanValoresPorDefecto() {
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.porcentaje()).isEqualByComparingTo("2.00");
        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("12.00");
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("8.00");
    }

    @Test
    void parametrosInvalidosSeTraducenAValidacion() {
        parametros.valores.put(LiquidarComisionService.CLAVE_REPARTO_PLATAFORMA, new BigDecimal("150"));
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        ValidacionException error = catchThrowableOfType(
                () -> servicio().liquidar(solicitud(10, "100")), ValidacionException.class);

        assertThat(error.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("parametros");
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isZero();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    void cantidadOPrecioInvalidosSeRechazan() {
        ValidacionException cantidad = catchThrowableOfType(
                () -> servicio().liquidar(solicitud(0, "100")), ValidacionException.class);
        ValidacionException precio = catchThrowableOfType(
                () -> servicio().liquidar(solicitud(10, "-1")), ValidacionException.class);

        assertThat(cantidad.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("cantidad");
        assertThat(precio.getErrores()).extracting(ValidacionException.ErrorCampo::campo)
                .contains("precio");
        assertThat(repositorio.contarPorTransaccion(TRANSACCION)).isZero();
    }

    @Test
    void filaHeredadaSinDetalleSeDevuelveSinFallar() {
        repositorio.guardar(new ComisionLiquidada(TRANSACCION, null, new BigDecimal("2.00"),
                new BigDecimal("20.00"), new BigDecimal("20.00"), BigDecimal.ZERO.setScale(2),
                null, null, null));

        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.nueva()).isFalse();
        assertThat(resultado.ordenId()).isEqualTo(ORDEN);
        assertThat(resultado.montoTotal()).isEqualByComparingTo("20.00");
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    void usaPreYCantidadRealesDeLaTransaccion() {
        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(4, "175.50"));

        assertThat(resultado.montoTotal()).isEqualByComparingTo("14.04");
        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("14.04");
    }

    @Test
    void repartoCompletoALaPlataformaDejaCeroAlComisionista() {
        parametros.valores.put(LiquidarComisionService.CLAVE_REPARTO_PLATAFORMA, new BigDecimal("100"));
        comisionistas.asignar(INVERSIONISTA, COMISIONISTA);

        ResultadoLiquidacionComision resultado = servicio().liquidar(solicitud(10, "100"));

        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("20.00");
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("0.00");
        assertThat(resultado.comisionistaId()).isEqualTo(COMISIONISTA);
    }

    private LiquidarComisionService servicio() {
        return servicio(RELOJ, trazas);
    }

    private LiquidarComisionService servicio(Clock reloj, TrazabilidadPort trazas) {
        return new LiquidarComisionService(repositorio, parametros, comisionistas,
                new CalculadoraComision(), new TransaccionLocalAdapter(), reloj,
                new RegistradorAuditoria(auditoria, trazas, reloj), trazas);
    }

    private static SolicitudLiquidacionComision solicitud(int cantidad, String precio) {
        return new SolicitudLiquidacionComision(TRANSACCION, ORDEN, INVERSIONISTA, cantidad,
                new BigDecimal(precio), LadoOrden.COMPRA, INSTANTE.minusSeconds(60), false, ACTOR);
    }

    private static final class ParametrosFalsos implements ParametrosPort {
        private final Map<String, BigDecimal> valores = new HashMap<>();

        @Override
        public Optional<BigDecimal> obtenerDecimal(String clave) {
            return Optional.ofNullable(valores.get(clave));
        }
    }

    private static final class ComisionistasFalsos implements AccesoComisionistaPort {
        private final Map<UUID, UUID> vigentes = new HashMap<>();
        private final List<UUID> consultados = new CopyOnWriteArrayList<>();

        private void asignar(UUID inversionista, UUID comisionista) {
            vigentes.put(inversionista, comisionista);
        }

        private List<UUID> consultados() {
            return consultados;
        }

        @Override
        public boolean puedeAcceder(UUID comisionistaId, UUID inversionistaId) {
            return comisionistaId != null && comisionistaId.equals(vigentes.get(inversionistaId));
        }

        @Override
        public Optional<UUID> comisionistaVigenteDe(UUID inversionistaId) {
            consultados.add(inversionistaId);
            return Optional.ofNullable(vigentes.get(inversionistaId));
        }
    }

    private static final class Trazas implements TrazabilidadPort {
        private String trace = TRAZA;

        @Override
        public String traceIdActual() {
            return trace;
        }
    }
}
