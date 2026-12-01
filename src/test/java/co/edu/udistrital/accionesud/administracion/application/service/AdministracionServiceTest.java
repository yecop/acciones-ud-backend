package co.edu.udistrital.accionesud.administracion.application.service;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudCertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudParametroSistema;
import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudRolUsuario;
import co.edu.udistrital.accionesud.administracion.application.dto.UsuarioConRol;
import co.edu.udistrital.accionesud.administracion.domain.exception.CambioRolPropioException;
import co.edu.udistrital.accionesud.administracion.domain.exception.LicenciaComisionistaDuplicadaException;
import co.edu.udistrital.accionesud.administracion.domain.exception.ParametroSistemaNoEncontradoException;
import co.edu.udistrital.accionesud.administracion.domain.exception.UltimoAdministradorException;
import co.edu.udistrital.accionesud.administracion.domain.exception.UsuarioNoEncontradoException;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;
import co.edu.udistrital.accionesud.administracion.infrastructure.adapter.out.persistence.AdministracionEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AdministracionServiceTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final Instant AHORA = Instant.parse("2026-03-10T15:00:00Z");

    private AdministracionEnMemoriaAdapter repositorio;
    private AuditoriaFalsa auditoria;
    private AvisoFalso aviso;
    private AdministracionService servicio;

    @BeforeEach
    void setUp() {
        repositorio = new AdministracionEnMemoriaAdapter();
        auditoria = new AuditoriaFalsa();
        aviso = new AvisoFalso();
        servicio = new AdministracionService(repositorio, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, () -> "trace-scrum48", Clock.fixed(AHORA, ZoneOffset.UTC)),
                aviso, Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    private List<String> campos(ValidacionException error) {
        return error.getErrores().stream().map(ValidacionException.ErrorCampo::campo).toList();
    }

    private SolicitudCertificacionComisionista certificacion(String licencia, String desde, String hasta,
                                                             boolean activo) {
        return new SolicitudCertificacionComisionista(licencia, "AMV", desde, hasta, activo);
    }

    @Test
    @DisplayName("El rol se persiste y la auditoría guarda actor y traceId")
    void cambiarRolPersisteYAudita() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        UsuarioConRol resultado = servicio.cambiarRol(usuario, new SolicitudRolUsuario("legal"), ACTOR);

        assertThat(resultado.rol()).isEqualTo("LEGAL");
        assertThat(repositorio.buscarUsuario(usuario).orElseThrow().rol()).isEqualTo("LEGAL");
        assertThat(auditoria.registros()).singleElement().satisfies(registro -> {
            assertThat(registro.accion()).isEqualTo("ROL_USUARIO_ACTUALIZADO");
            assertThat(registro.actorId()).isEqualTo(ACTOR);
            assertThat(registro.traceId()).isEqualTo("trace-scrum48");
            assertThat(registro.detalle())
                    .containsEntry("rolAnterior", "INVERSIONISTA")
                    .containsEntry("rolNuevo", "LEGAL");
        });
    }

    @Test
    @DisplayName("Repetir el mismo rol no audita una escritura inexistente")
    void mismoRolNoAudita() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        servicio.cambiarRol(usuario, new SolicitudRolUsuario("inversionista"), ACTOR);

        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Un rol inexistente se rechaza con campo rol")
    void rolInexistenteSeRechaza() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        ValidacionException error = capturar(ValidacionException.class,
                () -> servicio.cambiarRol(usuario, new SolicitudRolUsuario("SUPERADMIN"), ACTOR));

        assertThat(campos(error)).containsExactly("rol");
        assertThat(repositorio.buscarUsuario(usuario).orElseThrow().rol()).isEqualTo("INVERSIONISTA");
    }

    @Test
    @DisplayName("Un usuario inexistente responde 404")
    void usuarioInexistenteSeRechaza() {
        UUID usuario = UUID.randomUUID();

        assertThat(capturar(UsuarioNoEncontradoException.class,
                () -> servicio.cambiarRol(usuario, new SolicitudRolUsuario("LEGAL"), ACTOR)))
                .isNotNull();
    }

    @Test
    @DisplayName("Un administrador no puede cambiarse su propio rol")
    void cambioRolPropioSeRechaza() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "ADMIN", "ACTIVO");
        repositorio.registrarUsuario(UUID.randomUUID(), "ADMIN", "ACTIVO");

        assertThat(capturar(CambioRolPropioException.class,
                () -> servicio.cambiarRol(usuario, new SolicitudRolUsuario("LEGAL"), usuario)))
                .isNotNull();
    }

    @Test
    @DisplayName("No se puede dejar el sistema sin administradores activos")
    void ultimoAdministradorSeRechaza() {
        UUID unicoAdmin = UUID.randomUUID();
        repositorio.registrarUsuario(unicoAdmin, "ADMIN", "ACTIVO");

        assertThat(capturar(UltimoAdministradorException.class,
                () -> servicio.cambiarRol(unicoAdmin, new SolicitudRolUsuario("LEGAL"), ACTOR)))
                .isNotNull();
    }

    @Test
    @DisplayName("Solo un usuario ACTIVO puede cambiar de rol")
    void usuarioInactivoSeRechaza() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "PENDIENTE_ALTA");

        ValidacionException error = capturar(ValidacionException.class,
                () -> servicio.cambiarRol(usuario, new SolicitudRolUsuario("LEGAL"), ACTOR));

        assertThat(campos(error)).containsExactly("usuarioId");
    }

    @Test
    @DisplayName("Asignar COMISIONISTA exige la certificación aprobada")
    void comisionistaSinCertificacionSeRechaza() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        ValidacionException error = capturar(ValidacionException.class,
                () -> servicio.cambiarRol(usuario, new SolicitudRolUsuario("COMISIONISTA"), ACTOR));

        assertThat(campos(error)).containsExactly("rol");
    }

    @Test
    @DisplayName("Una certificación no vigente no permite asignar COMISIONISTA")
    void certificacionNoVigenteNoPermiteAsignarComisionista() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");
        servicio.aprobar(usuario, certificacion("LIC-003", "2024-01-01", "2025-01-01", false), ACTOR);

        ValidacionException error = capturar(ValidacionException.class,
                () -> servicio.cambiarRol(usuario, new SolicitudRolUsuario("COMISIONISTA"), ACTOR));

        assertThat(campos(error)).containsExactly("rol");
        assertThat(repositorio.buscarUsuario(usuario).orElseThrow().rol()).isEqualTo("INVERSIONISTA");
    }

    @Test
    @DisplayName("Retirar COMISIONISTA desactiva la certificación para revocar el acceso")
    void retirarComisionistaDesactivaCertificacion() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");
        servicio.aprobar(usuario, certificacion("LIC-004", "2025-01-01", "2027-12-31", true), ACTOR);
        servicio.cambiarRol(usuario, new SolicitudRolUsuario("COMISIONISTA"), ACTOR);

        servicio.cambiarRol(usuario, new SolicitudRolUsuario("LEGAL"), ACTOR);

        assertThat(repositorio.buscarComisionista(usuario).orElseThrow().activo()).isFalse();
        assertThat(auditoria.registros()).last()
                .satisfies(registro -> assertThat(registro.detalle())
                        .containsEntry("certificacionDesactivada", "true"));
    }

    @Test
    @DisplayName("La certificación se guarda, se audita y habilita el rol COMISIONISTA")
    void certificacionAprobadaHabilitaRolComisionista() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        CertificacionComisionista certificacion = servicio.aprobar(usuario,
                certificacion("LIC-001", "2025-01-01", "2027-12-31", true), ACTOR);
        servicio.cambiarRol(usuario, new SolicitudRolUsuario("COMISIONISTA"), ACTOR);

        assertThat(certificacion.habilitadoEn(java.time.LocalDate.of(2026, 3, 10))).isTrue();
        assertThat(repositorio.buscarUsuario(usuario).orElseThrow().rol()).isEqualTo("COMISIONISTA");
        assertThat(auditoria.registros()).extracting(RegistroAuditoria::accion)
                .containsExactly("CERTIFICACION_COMISIONISTA_ACTUALIZADA", "ROL_USUARIO_ACTUALIZADO");
    }

    @Test
    @DisplayName("Una licencia duplicada se rechaza sin escribir")
    void licenciaDuplicadaSeRechaza() {
        UUID primero = UUID.randomUUID();
        UUID segundo = UUID.randomUUID();
        repositorio.registrarUsuario(primero, "COMISIONISTA", "ACTIVO");
        repositorio.registrarUsuario(segundo, "INVERSIONISTA", "ACTIVO");
        servicio.aprobar(primero, certificacion("LIC-001", "2025-01-01", null, true), ACTOR);
        auditoria.limpiar();

        assertThat(capturar(LicenciaComisionistaDuplicadaException.class,
                () -> servicio.aprobar(segundo, certificacion("LIC-001", "2025-01-01", null, true), ACTOR)))
                .isNotNull();
        assertThat(repositorio.buscarComisionista(segundo)).isEmpty();
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Una certificación vencida o con fechas invertidas no se activa")
    void fechasDeCertificacionInvalidasSeRechazan() {
        UUID usuario = UUID.randomUUID();
        repositorio.registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        ValidacionException invertida = capturar(ValidacionException.class,
                () -> servicio.aprobar(usuario, certificacion("LIC-002", "2026-01-10", "2026-01-01", false), ACTOR));
        ValidacionException vencida = capturar(ValidacionException.class,
                () -> servicio.aprobar(usuario, certificacion("LIC-002", "2024-01-01", "2025-01-01", true), ACTOR));

        assertThat(campos(invertida)).containsExactly("certificadoHasta");
        assertThat(campos(vencida)).containsExactly("certificadoHasta");
    }

    @Test
    @DisplayName("Actualizar un parámetro lo persiste, avisa a la caché y audita")
    void parametroSeActualizaYAvisa() {
        ParametroSistema actualizado = servicio.actualizar("comision.porcentaje",
                new SolicitudParametroSistema("2.50", "Nuevo porcentaje"), ACTOR);

        assertThat(actualizado.valor()).isEqualTo("2.50");
        assertThat(repositorio.buscarParametro("comision.porcentaje").orElseThrow().valor())
                .isEqualTo("2.50");
        assertThat(aviso.claves()).containsExactly("comision.porcentaje");
        assertThat(auditoria.registros()).singleElement().satisfies(registro -> {
            assertThat(registro.accion()).isEqualTo("PARAMETRO_SISTEMA_ACTUALIZADO");
            assertThat(registro.detalle())
                    .containsEntry("valorAnterior", "2.00")
                    .containsEntry("valorNuevo", "2.50");
        });
    }

    @Test
    @DisplayName("El mismo valor no reescribe ni audita")
    void parametroSinCambiosNoAudita() {
        servicio.actualizar("comision.porcentaje", new SolicitudParametroSistema("2.00", null), ACTOR);

        assertThat(auditoria.registros()).isEmpty();
        assertThat(aviso.claves()).isEmpty();
    }

    @Test
    @DisplayName("Valores de porcentaje inválidos se rechazan")
    void valoresDePorcentajeInvalidosSeRechazan() {
        assertThat(campos(capturar(ValidacionException.class,
                () -> servicio.actualizar("comision.porcentaje",
                        new SolicitudParametroSistema("dos", null), ACTOR)))).containsExactly("valor");
        assertThat(campos(capturar(ValidacionException.class,
                () -> servicio.actualizar("comision.porcentaje",
                        new SolicitudParametroSistema("120", null), ACTOR)))).containsExactly("valor");
        assertThat(campos(capturar(ValidacionException.class,
                () -> servicio.actualizar("comision.porcentaje",
                        new SolicitudParametroSistema("2.123", null), ACTOR)))).containsExactly("valor");
        assertThat(auditoria.registros()).isEmpty();
    }

    @Test
    @DisplayName("Un parámetro inexistente responde 404")
    void parametroInexistenteSeRechaza() {
        assertThat(capturar(ParametroSistemaNoEncontradoException.class,
                () -> servicio.actualizar("comision.desconocida",
                        new SolicitudParametroSistema("1", null), ACTOR)))
                .isNotNull();
    }

    private static <T extends Throwable> T capturar(Class<T> tipo,
                                                   org.assertj.core.api.ThrowableAssert.ThrowingCallable accion) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(accion, tipo);
    }

    private static final class AuditoriaFalsa implements RegistroAuditoriaPort {
        private final List<RegistroAuditoria> registros = new ArrayList<>();

        @Override
        public void registrar(RegistroAuditoria registro) {
            registros.add(registro);
        }

        List<RegistroAuditoria> registros() {
            return registros;
        }

        void limpiar() {
            registros.clear();
        }
    }

    private static final class AvisoFalso implements co.edu.udistrital.accionesud.shared.application.port.out.AvisoCambioParametrosPort {
        private final List<String> claves = new ArrayList<>();

        @Override
        public void parametroActualizado(String clave) {
            claves.add(clave);
        }

        List<String> claves() {
            return claves;
        }
    }
}
