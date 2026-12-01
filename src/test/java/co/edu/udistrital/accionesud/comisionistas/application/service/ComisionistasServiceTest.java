package co.edu.udistrital.accionesud.comisionistas.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.comisionistas.domain.exception.ClienteNoEncontradoException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.ComisionistaNoEncontradoException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.ComisionistaNoHabilitadoException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaDuplicadaException;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaNoEncontradaException;
import co.edu.udistrital.accionesud.comisionistas.domain.model.AsociacionVigente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.evento.EventoDominio;
import co.edu.udistrital.accionesud.shared.domain.evento.Eventos;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.transaccion.TransaccionLocalAdapter;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Reglas de SCRUM-52 sobre un repositorio en memoria. */
@DisplayName("ComisionistasService")
class ComisionistasServiceTest {

    private static final String TRACE = "trace-comisionistas";
    private static final LocalDate HOY = LocalDate.of(2026, 11, 29);

    private ComisionistasEnMemoria repositorio;
    private AuditoriaEnMemoriaAdapter auditoria;
    private final List<EventoDominio> eventos = new CopyOnWriteArrayList<>();
    private ComisionistasService servicio;

    private Comisionista carlos;
    private Comisionista andrea;
    private UUID laura;

    @BeforeEach
    void preparar() {
        repositorio = new ComisionistasEnMemoria();
        auditoria = new AuditoriaEnMemoriaAdapter();
        Clock reloj = Clock.fixed(Instant.parse("2026-11-29T15:00:00Z"), ZoneOffset.UTC);
        servicio = new ComisionistasService(repositorio, new TransaccionLocalAdapter(),
                new RegistradorAuditoria(auditoria, () -> TRACE, reloj), eventos::add, reloj);
        carlos = repositorio.agregarComisionista("Carlos", true, HOY.minusYears(1), null);
        andrea = repositorio.agregarComisionista("Andrea", true, HOY.minusYears(2), HOY.plusMonths(6));
        laura = repositorio.agregarInversionista("Laura");
    }

    private List<String> accionesAuditadas() {
        return auditoria.registros().stream().map(RegistroAuditoria::accion).toList();
    }

    private List<String> cambiosPublicados() {
        return eventos.stream().map(e -> ((Eventos.AsociacionComisionistaCambiada) e).cambio()).toList();
    }

    // ------------------------------------------------------------------ disponibles

    @Test
    void soloOfreceComisionistasActivosYConCertificacionVigente() {
        repositorio.agregarComisionista("Inactivo", false, HOY.minusYears(1), null);
        repositorio.agregarComisionista("Vencido", true, HOY.minusYears(3), HOY.minusDays(1));
        repositorio.agregarComisionista("Futuro", true, HOY.plusDays(1), null);

        assertThat(servicio.listarDisponibles()).extracting(Comisionista::nombre)
                .containsExactly("Carlos", "Andrea");
    }

    @Test
    void laCertificacionVigeHastaElUltimoDiaIncluido() {
        Comisionista ultimoDia = repositorio.agregarComisionista("UltimoDia", true, HOY.minusYears(1), HOY);

        assertThat(servicio.asociar(laura, ultimoDia.id()).comisionista().id()).isEqualTo(ultimoDia.id());
    }

    // ------------------------------------------------------------------ asignar

    @Test
    void asignaElComisionistaYDejaAuditoriaYEvento() {
        AsociacionVigente asociacion = servicio.asociar(laura, carlos.id());

        assertThat(asociacion.asociacion().vigente()).isTrue();
        assertThat(servicio.consultar(laura)).get()
                .extracting(a -> a.comisionista().id()).isEqualTo(carlos.id());
        assertThat(accionesAuditadas()).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA");
        RegistroAuditoria registro = auditoria.registros().get(0);
        assertThat(registro.actorId()).isEqualTo(laura);
        assertThat(registro.entidadId()).isEqualTo(asociacion.asociacion().id().toString());
        assertThat(registro.detalle()).containsEntry("comisionistaId", carlos.id().toString());
        assertThat(registro.traceId()).isEqualTo(TRACE);
        assertThat(cambiosPublicados()).containsExactly("ASIGNADA");
    }

    @Test
    void rechazaUnComisionistaInactivoOConLaCertificacionVencidaSinCambiarNada() {
        Comisionista inactivo = repositorio.agregarComisionista("Inactivo", false, HOY.minusYears(1), null);
        Comisionista vencido = repositorio.agregarComisionista("Vencido", true, HOY.minusYears(3), HOY.minusDays(1));
        servicio.asociar(laura, carlos.id());
        auditoria.limpiar();
        eventos.clear();

        assertThatThrownBy(() -> servicio.asociar(laura, inactivo.id()))
                .isInstanceOf(ComisionistaNoHabilitadoException.class);
        assertThatThrownBy(() -> servicio.asociar(laura, vencido.id()))
                .isInstanceOf(ComisionistaNoHabilitadoException.class);

        assertThat(servicio.consultar(laura)).get()
                .extracting(a -> a.comisionista().id()).isEqualTo(carlos.id());
        assertThat(auditoria.registros()).isEmpty();
        assertThat(eventos).isEmpty();
    }

    @Test
    void rechazaUnComisionistaInexistenteYUnaSolicitudSinComisionista() {
        assertThatThrownBy(() -> servicio.asociar(laura, UUID.randomUUID()))
                .isInstanceOf(ComisionistaNoEncontradoException.class);
        assertThatThrownBy(() -> servicio.asociar(laura, null)).isInstanceOf(ValidacionException.class);
        assertThat(servicio.consultar(laura)).isEmpty();
    }

    @Test
    void repetirConElMismoComisionistaNoCreaOtraRelacionNiAudita() {
        AsociacionVigente primera = servicio.asociar(laura, carlos.id());

        AsociacionVigente segunda = servicio.asociar(laura, carlos.id());

        assertThat(segunda.asociacion().id()).isEqualTo(primera.asociacion().id());
        assertThat(repositorio.asociaciones).hasSize(1);
        assertThat(accionesAuditadas()).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA");
    }

    // ------------------------------------------------------------------ cambiar y terminar

    @Test
    void cambiarDeComisionistaFinalizaLaRelacionAnteriorYCreaLaNueva() {
        AsociacionVigente conCarlos = servicio.asociar(laura, carlos.id());

        AsociacionVigente conAndrea = servicio.asociar(laura, andrea.id());

        assertThat(conAndrea.asociacion().id()).isNotEqualTo(conCarlos.asociacion().id());
        assertThat(repositorio.asociaciones).hasSize(2);
        assertThat(repositorio.asociaciones.get(0).finalizadaEn()).isNotNull();
        assertThat(servicio.consultar(laura)).get()
                .extracting(a -> a.comisionista().id()).isEqualTo(andrea.id());
        assertThat(accionesAuditadas()).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA",
                "ASOCIACION_COMISIONISTA_FINALIZADA", "ASOCIACION_COMISIONISTA_ASIGNADA");
        assertThat(auditoria.registros().get(1).detalle()).containsEntry("motivo", "CAMBIO_DE_COMISIONISTA");
        assertThat(auditoria.registros().get(2).detalle())
                .containsEntry("comisionistaAnteriorId", carlos.id().toString());
        assertThat(cambiosPublicados()).containsExactly("ASIGNADA", "FINALIZADA", "ASIGNADA");
        Eventos.AsociacionComisionistaCambiada fin = (Eventos.AsociacionComisionistaCambiada) eventos.get(1);
        assertThat(fin.comisionistaId()).isEqualTo(carlos.id());
    }

    @Test
    void elComisionistaAnteriorPierdeAlClienteAlCambiar() {
        servicio.asociar(laura, carlos.id());
        servicio.asociar(laura, andrea.id());

        assertThat(servicio.listarClientes(carlos.id(), 0, 20).contenido()).isEmpty();
        assertThatThrownBy(() -> servicio.obtenerCliente(carlos.id(), laura))
                .isInstanceOf(ClienteNoEncontradoException.class);
        assertThat(servicio.obtenerCliente(andrea.id(), laura).id()).isEqualTo(laura);
    }

    @Test
    void finalizarTerminaLaRelacionYAudita() {
        servicio.asociar(laura, carlos.id());

        assertThat(servicio.finalizar(laura)).isTrue();

        assertThat(servicio.consultar(laura)).isEmpty();
        assertThat(servicio.listarClientes(carlos.id(), 0, 20).totalElementos()).isZero();
        assertThat(accionesAuditadas()).containsExactly("ASOCIACION_COMISIONISTA_ASIGNADA",
                "ASOCIACION_COMISIONISTA_FINALIZADA");
        assertThat(auditoria.registros().get(1).detalle()).containsEntry("motivo", "SOLICITUD_DEL_INVERSIONISTA");
        assertThat(cambiosPublicados()).containsExactly("ASIGNADA", "FINALIZADA");
    }

    @Test
    void finalizarSinRelacionVigenteNoAuditaNada() {
        assertThat(servicio.finalizar(laura)).isFalse();
        assertThat(auditoria.registros()).isEmpty();
        assertThat(eventos).isEmpty();
    }

    // ------------------------------------------------------------------ clientes

    @Test
    void elComisionistaSoloVeSusClientes() {
        UUID mateo = repositorio.agregarInversionista("Mateo");
        servicio.asociar(laura, carlos.id());
        servicio.asociar(mateo, andrea.id());

        assertThat(servicio.listarClientes(carlos.id(), 0, 20).contenido()).extracting(c -> c.id())
                .containsExactly(laura);
        assertThatThrownBy(() -> servicio.obtenerCliente(carlos.id(), mateo))
                .isInstanceOf(ClienteNoEncontradoException.class);
        assertThatThrownBy(() -> servicio.obtenerCliente(carlos.id(), UUID.randomUUID()))
                .isInstanceOf(ClienteNoEncontradoException.class);
    }

    @Test
    void validaLaPaginacion() {
        assertThatThrownBy(() -> servicio.listarClientes(carlos.id(), -1, 20)).isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> servicio.listarClientes(carlos.id(), 0, 0)).isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> servicio.listarClientes(carlos.id(), 0, 101)).isInstanceOf(ValidacionException.class);
    }

    // ------------------------------------------------------------------ estrategias

    @Test
    void creaYArchivaUnaEstrategiaParaSuClienteConAuditoria() {
        servicio.asociar(laura, carlos.id());

        Estrategia estrategia = servicio.crear(carlos.id(), laura, "  Crecimiento  ", "Tecnología");
        Estrategia archivada = servicio.actualizar(carlos.id(), estrategia.id(), null, null, EstadoEstrategia.ARCHIVADA);

        assertThat(estrategia.nombre()).isEqualTo("Crecimiento");
        assertThat(archivada.estado()).isEqualTo(EstadoEstrategia.ARCHIVADA);
        assertThat(archivada.descripcion()).isEqualTo("Tecnología");
        assertThat(servicio.listar(carlos.id(), laura, EstadoEstrategia.ACTIVA, 0, 20).contenido()).isEmpty();
        assertThat(servicio.listar(carlos.id(), null, EstadoEstrategia.ARCHIVADA, 0, 20).contenido())
                .extracting(Estrategia::id).containsExactly(estrategia.id());
        assertThat(accionesAuditadas()).endsWith("ESTRATEGIA_CREADA", "ESTRATEGIA_ACTUALIZADA");
    }

    @Test
    void noCreaEstrategiasParaClientesAjenos() {
        UUID mateo = repositorio.agregarInversionista("Mateo");
        servicio.asociar(mateo, andrea.id());

        assertThatThrownBy(() -> servicio.crear(carlos.id(), mateo, "Crecimiento", null))
                .isInstanceOf(ClienteNoEncontradoException.class);
        assertThat(repositorio.estrategias).isEmpty();
    }

    @Test
    void noRepiteNombreParaElMismoCliente() {
        servicio.asociar(laura, carlos.id());
        servicio.crear(carlos.id(), laura, "Crecimiento", null);

        assertThatThrownBy(() -> servicio.crear(carlos.id(), laura, "Crecimiento", "otra"))
                .isInstanceOf(EstrategiaDuplicadaException.class);
    }

    @Test
    void lasEstrategiasDejanDeSerVisiblesCuandoTerminaLaRelacion() {
        servicio.asociar(laura, carlos.id());
        Estrategia estrategia = servicio.crear(carlos.id(), laura, "Crecimiento", null);

        servicio.asociar(laura, andrea.id());

        assertThat(servicio.listar(carlos.id(), null, null, 0, 20).contenido()).isEmpty();
        assertThatThrownBy(() -> servicio.actualizar(carlos.id(), estrategia.id(), "Otro", null, null))
                .isInstanceOf(EstrategiaNoEncontradaException.class);
        assertThat(servicio.listar(andrea.id(), null, null, 0, 20).contenido()).isEmpty();
    }

    @Test
    void validaElNombreDeLaEstrategia() {
        servicio.asociar(laura, carlos.id());

        assertThatThrownBy(() -> servicio.crear(carlos.id(), laura, " ", null)).isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> servicio.crear(carlos.id(), laura, "x".repeat(101), null))
                .isInstanceOf(ValidacionException.class);
        assertThatThrownBy(() -> servicio.crear(carlos.id(), null, "Crecimiento", null))
                .isInstanceOf(ValidacionException.class);
    }

    @Test
    void actualizarSinCambiosNoAudita() {
        servicio.asociar(laura, carlos.id());
        Estrategia estrategia = servicio.crear(carlos.id(), laura, "Crecimiento", null);
        auditoria.limpiar();

        servicio.actualizar(carlos.id(), estrategia.id(), "Crecimiento", null, EstadoEstrategia.ACTIVA);

        assertThat(auditoria.registros()).isEmpty();
    }
}
