package co.edu.udistrital.accionesud.ordenes.infrastructure;

import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.service.LiquidarComisionService;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionLiquidada;
import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.ordenes.domain.service.CalculadoraComision;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.parametros.ParametrosSistemaMemoriaAdapter;
import co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence.ComisionLiquidacionJdbcAdapter;
import co.edu.udistrital.accionesud.support.PostgresSpringSupport;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SCRUM-45 contra PostgreSQL real (V14 + V18): una sola comisión por transacción, suma exacta,
 * reintentos que no mutan la fila, CHECK de comisionista y compatibilidad con INSERTs que no
 * mencionan las columnas nuevas. Está en el guard del CI.
 */
@SpringBootTest
@ActiveProfiles("dev")
class ComisionLiquidacionPostgresIntegrationTest extends PostgresSpringSupport {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("accionesud.auth.reintento.habilitado", () -> "false");
        registry.add("accionesud.auth.demo.habilitado", () -> "false");
        registry.add("accionesud.notificaciones.reintento.habilitado", () -> "false");
        registry.add("accionesud.notificaciones.canales.email", () -> "simulado");
        registry.add("accionesud.mercados.cotizaciones.actualizador-habilitado", () -> "false");
        registry.add("accionesud.mercados.cotizaciones.cache.tipo", () -> "memoria");
        registry.add("management.health.redis.enabled", () -> "false");
    }

    private static final Instant INSTANTE = Instant.parse("2026-11-29T10:15:30Z");
    private static final Clock RELOJ = Clock.fixed(INSTANTE, ZoneOffset.UTC);
    private static final String TRAZA = "9f8e7d6c-5b4a-4938-8271-6f5e4d3c2b1a";

    private ComisionLiquidacionJdbcAdapter repositorio;
    private UUID usuarioId;
    private UUID cuentaId;
    private UUID ordenId;
    private UUID transaccionId;
    private UUID comisionistaId;
    private UUID asignacionId;

    @BeforeEach
    void preparar() {
        repositorio = new ComisionLiquidacionJdbcAdapter(jdbc);
        usuarioId = UUID.randomUUID();
        cuentaId = UUID.randomUUID();
        ordenId = UUID.randomUUID();
        transaccionId = UUID.randomUUID();
        String sufijo = UUID.randomUUID().toString();

        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Liquidación', ?, 'hash')""", usuarioId, sufijo + "@example.test");
        jdbc.update("INSERT INTO inversionista (usuario_id, nivel_experiencia_id) VALUES (?, 1)", usuarioId);
        jdbc.update("INSERT INTO cuenta_corretaje (id, inversionista_id) VALUES (?, ?)", cuentaId, usuarioId);
        Integer accionId = jdbc.queryForObject("SELECT id FROM accion WHERE ticker = 'AAPL'", Integer.class);
        jdbc.update("""
                INSERT INTO orden (id, cuenta_id, accion_id, tipo_orden_id, estado_orden_id,
                                   creada_por_id, validada_por_id, validada_en, lado, cantidad, trace_id)
                VALUES (?, ?, ?, 1, 1, ?, ?, now(), 'COMPRA', 10, ?)""",
                ordenId, cuentaId, accionId, usuarioId, usuarioId, sufijo);
        jdbc.update("""
                INSERT INTO transaccion (id, orden_id, cantidad_ejecutada, precio_ejecucion,
                                         ejecutada_en, trace_id)
                VALUES (?, ?, 10, 100.00, ?, ?)""", transaccionId, ordenId, Timestamp.from(INSTANTE), sufijo);
    }

    @AfterEach
    void limpiarFilasPropias() {
        jdbc.update("DELETE FROM comision WHERE transaccion_id = ?", transaccionId);
        jdbc.update("DELETE FROM transaccion WHERE id = ?", transaccionId);
        jdbc.update("DELETE FROM orden WHERE id = ?", ordenId);
        jdbc.update("DELETE FROM cuenta_corretaje WHERE id = ?", cuentaId);
        if (asignacionId != null) {
            jdbc.update("DELETE FROM asignacion_comisionista WHERE id = ?", asignacionId);
        }
        if (comisionistaId != null) {
            jdbc.update("DELETE FROM comisionista WHERE usuario_id = ?", comisionistaId);
            jdbc.update("DELETE FROM usuario WHERE id = ?", comisionistaId);
        }
        jdbc.update("DELETE FROM inversionista WHERE usuario_id = ?", usuarioId);
        jdbc.update("DELETE FROM usuario WHERE id = ?", usuarioId);
    }

    @Test
    void restriccionesGarantizanUnaSolaComision() {
        ComisionLiquidada comision = comision(null);

        assertThat(repositorio.guardar(comision)).isTrue();
        assertThat(repositorio.guardar(comision)).isFalse();
        assertThat(repositorio.contarPorTransaccion(transaccionId)).isEqualTo(1);
    }

    @Test
    void restriccionesGarantizanSumaExacta() {
        repositorio.guardar(comision(null));

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE comision SET monto_plataforma = monto_plataforma + 0.01 WHERE transaccion_id = ?",
                transaccionId))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void reintentoConservaLiquidadaEnYTraceId() {
        repositorio.guardar(comision(null));
        ComisionLiquidada otra = new ComisionLiquidada(transaccionId, ordenId, new BigDecimal("3.00"),
                new BigDecimal("30.00"), new BigDecimal("30.00"), BigDecimal.ZERO.setScale(2), null,
                INSTANTE.plusSeconds(3600), "otro-trace");

        assertThat(repositorio.guardar(otra)).isFalse();
        ComisionLiquidada persistida = repositorio.buscarPorTransaccion(transaccionId).orElseThrow();
        assertThat(persistida.montoTotal()).isEqualByComparingTo("20.00");
        assertThat(persistida.liquidadaEn()).isEqualTo(INSTANTE);
        assertThat(persistida.traceId()).isEqualTo(TRAZA);
    }

    @Test
    void comisionSinComisionistaExigeMontoComisionistaCero() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO comision (transaccion_id, porcentaje, monto_total,
                                      monto_plataforma, monto_comisionista)
                VALUES (?, 2.00, 20.00, 19.99, 0.01)""", transaccionId))
                .isInstanceOf(DataAccessException.class);

        assertThat(repositorio.guardar(comision(null))).isTrue();
        assertThat(repositorio.buscarPorTransaccion(transaccionId).orElseThrow().montoComisionista())
                .isEqualByComparingTo("0.00");
    }

    @Test
    void comisionRequiereTransaccionExistente() {
        UUID inexistente = UUID.randomUUID();

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO comision (transaccion_id, porcentaje, monto_total,
                                      monto_plataforma, monto_comisionista)
                VALUES (?, 2.00, 20.00, 20.00, 0.00)""", inexistente))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void comisionTieneTraceIdTrasV18() {
        assertThat(columna("trace_id")).isEqualTo("YES");
        assertThat(columna("orden_id")).isEqualTo("YES");

        // INSERT compatible con SCRUM-43: no menciona las columnas añadidas en V18.
        jdbc.update("""
                INSERT INTO comision (transaccion_id, porcentaje, monto_total,
                                      monto_plataforma, monto_comisionista)
                VALUES (?, 2.00, 20.00, 20.00, 0.00)
                ON CONFLICT (transaccion_id) DO NOTHING""", transaccionId);
        assertThat(repositorio.guardar(comision(null))).isFalse();
        ComisionLiquidada heredada = repositorio.buscarPorTransaccion(transaccionId).orElseThrow();
        assertThat(heredada.ordenId()).isNull();
        assertThat(heredada.liquidadaEn()).isNull();
        assertThat(heredada.traceId()).isNull();
        assertThat(heredada.montoTotal()).isEqualByComparingTo("20.00");
    }

    @Test
    void liquidacionConComisionistaPersisteElDetalle() {
        registrarComisionista();
        // El comisionista snapshotado en la orden es el que manda, no la asignación vigente.
        jdbc.update("UPDATE orden SET comisionista_id = ? WHERE id = ?", comisionistaId, ordenId);
        AuditoriaEnMemoriaAdapter auditoria = new AuditoriaEnMemoriaAdapter();
        LiquidarComisionService servicio = servicio(auditoria);

        ResultadoLiquidacionComision resultado = servicio.liquidar(solicitud());

        assertThat(resultado.nueva()).isTrue();
        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("12.00");
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("8.00");
        ComisionLiquidada persistida = repositorio.buscarPorTransaccion(transaccionId).orElseThrow();
        assertThat(persistida.porcentaje()).isEqualByComparingTo("2.00");
        assertThat(persistida.montoTotal()).isEqualByComparingTo("20.00");
        assertThat(persistida.comisionistaId()).isEqualTo(comisionistaId);
        assertThat(persistida.ordenId()).isEqualTo(ordenId);
        assertThat(persistida.liquidadaEn()).isEqualTo(INSTANTE);
        assertThat(persistida.traceId()).isEqualTo(TRAZA);
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void servicioLiquidaYReintentaConPostgres() {
        AuditoriaEnMemoriaAdapter auditoria = new AuditoriaEnMemoriaAdapter();
        LiquidarComisionService servicio = servicio(auditoria);

        ResultadoLiquidacionComision primero = servicio.liquidar(solicitud());
        ResultadoLiquidacionComision segundo = servicio.liquidar(solicitud());

        assertThat(primero.nueva()).isTrue();
        assertThat(segundo).usingRecursiveComparison().ignoringFields("nueva").isEqualTo(primero);
        assertThat(segundo.nueva()).isFalse();
        assertThat(repositorio.contarPorTransaccion(transaccionId)).isEqualTo(1);
        assertThat(auditoria.registros()).hasSize(1);
    }

    @Test
    void ordenDirectaIgnoraLaAsignacionVigenteDelInversionista() {
        registrarComisionista();
        asignacionId = UUID.randomUUID();
        jdbc.update("INSERT INTO asignacion_comisionista (id, inversionista_id, comisionista_id) "
                        + "VALUES (?, ?, ?)", asignacionId, usuarioId, comisionistaId);

        var datosOrden = repositorio.buscarDatosOrden(ordenId).orElseThrow();
        assertThat(datosOrden.inversionistaId()).isEqualTo(usuarioId);
        assertThat(datosOrden.comisionistaId()).isNull();

        ResultadoLiquidacionComision resultado = servicio(new AuditoriaEnMemoriaAdapter()).liquidar(solicitud());

        assertThat(resultado.comisionistaId()).isNull();
        assertThat(resultado.montoComisionista()).isEqualByComparingTo("0.00");
        assertThat(resultado.montoPlataforma()).isEqualByComparingTo("20.00");
    }

    @Test
    void datosDeLaOrdenSeLeenDelSnapshotAunqueElInversionistaCambieDeComisionista() {
        registrarComisionista();
        jdbc.update("UPDATE orden SET comisionista_id = ? WHERE id = ?", comisionistaId, ordenId);
        asignacionId = UUID.randomUUID();
        jdbc.update("INSERT INTO asignacion_comisionista (id, inversionista_id, comisionista_id) "
                        + "VALUES (?, ?, ?)", asignacionId, usuarioId, comisionistaId);

        var datosOrden = repositorio.buscarDatosOrden(ordenId).orElseThrow();
        assertThat(datosOrden.inversionistaId()).isEqualTo(usuarioId);
        assertThat(datosOrden.comisionistaId()).isEqualTo(comisionistaId);
    }

    private String columna(String nombre) {
        return jdbc.queryForObject("""
                SELECT is_nullable FROM information_schema.columns
                WHERE table_name = 'comision' AND column_name = ?""", String.class, nombre);
    }

    private void registrarComisionista() {
        comisionistaId = UUID.randomUUID();
        String licencia = "LIC-" + comisionistaId;
        jdbc.update("""
                INSERT INTO usuario (id, rol_id, estado_usuario_id, nombre, correo, contrasena_hash)
                VALUES (?, 1, 1, 'Comisionista', ?, 'hash')""",
                comisionistaId, licencia + "@example.test");
        jdbc.update("""
                INSERT INTO comisionista (usuario_id, numero_licencia, entidad_certificadora, certificado_desde)
                VALUES (?, ?, 'Entidad', DATE '2020-01-01')""", comisionistaId, licencia);
    }

    private ComisionLiquidada comision(UUID comisionista) {
        return new ComisionLiquidada(transaccionId, ordenId, new BigDecimal("2.00"),
                new BigDecimal("20.00"), comisionista == null ? new BigDecimal("20.00") : new BigDecimal("12.00"),
                comisionista == null ? BigDecimal.ZERO.setScale(2) : new BigDecimal("8.00"),
                comisionista, INSTANTE, TRAZA);
    }

    private SolicitudLiquidacionComision solicitud() {
        return new SolicitudLiquidacionComision(transaccionId, ordenId, 10,
                new BigDecimal("100.00"), LadoOrden.COMPRA, INSTANTE, false, usuarioId);
    }

    private LiquidarComisionService servicio(AuditoriaEnMemoriaAdapter auditoria) {
        TrazabilidadPort trazas = () -> TRAZA;
        return new LiquidarComisionService(repositorio, new ParametrosSistemaMemoriaAdapter(),
                new CalculadoraComision(), new TransaccionLocalAdapter(), RELOJ,
                new RegistradorAuditoria(auditoria, trazas, RELOJ), trazas);
    }
}
