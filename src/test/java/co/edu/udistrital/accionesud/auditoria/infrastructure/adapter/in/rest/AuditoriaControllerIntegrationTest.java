package co.edu.udistrital.accionesud.auditoria.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.domain.auditoria.ResultadoAuditoria;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato REST de SCRUM-42 sobre el adaptador de auditoría en memoria (perfil test). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditoriaControllerIntegrationTest {

    private static final String URL = "/api/v1/auditoria/eventos";

    @Autowired MockMvc mvc;
    @Autowired RegistroAuditoriaPort registroAuditoria;

    private final UUID actor = UUID.randomUUID();

    @BeforeEach
    void limpiar() {
        ((AuditoriaEnMemoriaAdapter) registroAuditoria).limpiar();
    }

    private void registrar(Instant fecha, String accion, UUID actorId, String referenciaId, String traceId) {
        registroAuditoria.registrar(new RegistroAuditoria(fecha, actorId, accion, "CUENTA", referenciaId,
                ResultadoAuditoria.EXITOSO, Map.of("origen", "prueba"), traceId));
    }

    private static RequestPostProcessor legal() {
        return user(UUID.randomUUID().toString()).roles("LEGAL");
    }

    private void sembrarEventos() {
        registrar(Instant.parse("2026-11-20T14:00:00Z"), "ORDEN_CREADA", actor, "ORD-1", "trace-1");
        registrar(Instant.parse("2026-11-21T14:00:00Z"), "ORDEN_CANCELADA", null, "ORD-2", "trace-2");
    }

    @Test
    void listaEventosConElContratoYMasRecientesPrimero() throws Exception {
        sembrarEventos();

        mvc.perform(get(URL).with(legal()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagina").value(0))
                .andExpect(jsonPath("$.tamano").value(20))
                .andExpect(jsonPath("$.totalElementos").value(2))
                .andExpect(jsonPath("$.totalPaginas").value(1))
                .andExpect(jsonPath("$.contenido[0].id").isNumber())
                .andExpect(jsonPath("$.contenido[0].tipo").value("ORDEN_CANCELADA"))
                .andExpect(jsonPath("$.contenido[0].actorId").value(nullValue()))
                .andExpect(jsonPath("$.contenido[0].referenciaId").value("ORD-2"))
                .andExpect(jsonPath("$.contenido[0].fecha").value("2026-11-21T14:00:00Z"))
                .andExpect(jsonPath("$.contenido[0].traceId").value("trace-2"))
                .andExpect(jsonPath("$.contenido[1].tipo").value("ORDEN_CREADA"))
                .andExpect(jsonPath("$.contenido[1].actorId").value(actor.toString()))
                .andExpect(jsonPath("$.contenido[1].referenciaId").value("ORD-1"))
                .andExpect(jsonPath("$.contenido[1].traceId").value("trace-1"));
    }

    @Test
    void filtraPorTipoReferenciaYFechas() throws Exception {
        sembrarEventos();

        mvc.perform(get(URL).param("tipo", "ORDEN_CANCELADA").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(1))
                .andExpect(jsonPath("$.contenido[0].traceId").value("trace-2"));
        mvc.perform(get(URL).param("referenciaId", "ORD-1").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(1))
                .andExpect(jsonPath("$.contenido[0].traceId").value("trace-1"));
        mvc.perform(get(URL).param("desde", "2026-11-21").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(1))
                .andExpect(jsonPath("$.contenido[0].traceId").value("trace-2"));
        mvc.perform(get(URL).param("hasta", "2026-11-20").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(1))
                .andExpect(jsonPath("$.contenido[0].traceId").value("trace-1"));
        mvc.perform(get(URL).param("desde", "2026-11-20").param("hasta", "2026-11-21").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(2));
        mvc.perform(get(URL).param("tipo", "INVENTADO").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(0));
    }

    @Test
    void paginaLosResultados() throws Exception {
        sembrarEventos();

        mvc.perform(get(URL).param("pagina", "1").param("tamano", "1").with(legal()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagina").value(1))
                .andExpect(jsonPath("$.tamano").value(1))
                .andExpect(jsonPath("$.totalElementos").value(2))
                .andExpect(jsonPath("$.totalPaginas").value(2))
                .andExpect(jsonPath("$.contenido.length()").value(1))
                .andExpect(jsonPath("$.contenido[0].tipo").value("ORDEN_CREADA"));

        mvc.perform(get(URL).param("pagina", "5").param("tamano", "1").with(legal()))
                .andExpect(jsonPath("$.totalElementos").value(2))
                .andExpect(jsonPath("$.contenido.length()").value(0));
    }

    @Test
    void validaLosParametros() throws Exception {
        mvc.perform(get(URL).param("pagina", "-1").param("tamano", "0")
                        .param("desde", "ayer").param("hasta", "2026-13-01").with(legal()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"))
                .andExpect(jsonPath("$.detalles.length()").value(4));

        mvc.perform(get(URL).param("desde", "2026-11-22").param("hasta", "2026-11-20").with(legal()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"))
                .andExpect(jsonPath("$.detalles[0].campo").value("desde"));

        mvc.perform(get(URL).param("tipo", "X".repeat(RegistroAuditoria.MAX_ACCION + 1)).with(legal()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detalles[0].campo").value("tipo"));
        mvc.perform(get(URL).param("referenciaId", "X".repeat(RegistroAuditoria.MAX_ENTIDAD_ID + 1)).with(legal()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detalles[0].campo").value("referenciaId"));

        mvc.perform(get(URL).param("tamano", "101").with(legal()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detalles[0].campo").value("tamano"));
        mvc.perform(get(URL).param("pagina", "muchas").with(legal()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("SOLICITUD_INVALIDA"));
    }

    @Test
    void exigeAutenticacionYRolLegal() throws Exception {
        sembrarEventos();

        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user(UUID.randomUUID().toString()).roles("ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user(UUID.randomUUID().toString()).roles("INVERSIONISTA")))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(legal())).andExpect(status().isOk());
    }

    @Test
    void tambienRespondeEnLaRutaCortaSolicitada() throws Exception {
        sembrarEventos();

        mvc.perform(get("/auditoria/eventos").with(legal()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElementos").value(2));
    }
}
