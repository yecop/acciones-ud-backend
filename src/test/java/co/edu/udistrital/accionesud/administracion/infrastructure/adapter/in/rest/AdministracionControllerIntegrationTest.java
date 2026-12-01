package co.edu.udistrital.accionesud.administracion.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.administracion.infrastructure.adapter.out.persistence.AdministracionEnMemoriaAdapter;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.port.out.AdministracionRepositoryPort;
import co.edu.udistrital.accionesud.auth.infrastructure.config.AuthProperties;
import co.edu.udistrital.accionesud.shared.application.port.out.RegistroAuditoriaPort;
import co.edu.udistrital.accionesud.shared.domain.auditoria.RegistroAuditoria;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.auditoria.AuditoriaEnMemoriaAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP y visibilidad posterior de la administración de roles, certificaciones y parámetros. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdministracionControllerIntegrationTest {

    private static final String ROLES = "/api/v1/admin/roles";
    private static final String PARAMETROS = "/api/v1/admin/parametros";
    private static final String COMISIONISTAS = "/api/v1/admin/comisionistas";

    @Autowired MockMvc mockMvc;
    @Autowired AdministracionRepositoryPort repositorio;
    @Autowired RegistroAuditoriaPort registroAuditoria;
    @Autowired JwtEncoder jwtEncoder;
    @Autowired AuthProperties authProperties;

    @BeforeEach
    void limpiarAuditoria() {
        enMemoria().limpiar();
        ((AuditoriaEnMemoriaAdapter) registroAuditoria).limpiar();
    }

    @Test
    void administracionUsaAdaptadorEnMemoria() {
        assertThat(repositorio).isInstanceOf(AdministracionEnMemoriaAdapter.class);
    }

    @Test
    void listadoUsuariosIndicaCertificacionVigenteYNombre() throws Exception {
        UUID comisionista = UUID.randomUUID();
        LocalDate hoy = LocalDate.now();
        enMemoria().registrarUsuario(comisionista, "Ana Pérez", "COMISIONISTA", "ACTIVO");
        enMemoria().guardarCertificacion(new CertificacionComisionista(comisionista,
                "LIC-LISTADO-" + comisionista, "AMV", hoy.minusDays(1), hoy.plusDays(1), true));

        mockMvc.perform(get("/api/v1/admin/usuarios")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + comisionista + "')].nombre")
                        .value(org.hamcrest.Matchers.contains("Ana Pérez")))
                .andExpect(jsonPath("$[?(@.id=='" + comisionista + "')].rol")
                        .value(org.hamcrest.Matchers.contains("COMISIONISTA")))
                .andExpect(jsonPath("$[?(@.id=='" + comisionista + "')].certificado")
                        .value(org.hamcrest.Matchers.contains(true)));
    }

    @Test
    void todosLosEndpointsExigenRolAdmin() throws Exception {
        UUID usuario = UUID.randomUUID();
        for (MockHttpServletRequestBuilder peticion : peticiones(usuario)) {
            mockMvc.perform(peticion).andExpect(status().isUnauthorized());
            mockMvc.perform(peticion.with(user(UUID.randomUUID().toString()).roles("INVERSIONISTA")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.codigo").value("ACCESO_DENEGADO"));
        }
    }

    @Test
    void cambiarRolSePersisteYAuditaConActorYTraceId() throws Exception {
        UUID usuario = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        String trace = UUID.randomUUID().toString();
        enMemoria().registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        mockMvc.perform(put("/api/v1/admin/usuarios/" + usuario + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", actor))
                        .header("X-Trace-Id", trace)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"legal\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usuarioId").value(usuario.toString()))
                .andExpect(jsonPath("$.rol").value("LEGAL"));

        assertThat(enMemoria().buscarUsuario(usuario).orElseThrow().rol()).isEqualTo("LEGAL");
        assertThat(registros()).singleElement().satisfies(registro -> {
            assertThat(registro.accion()).isEqualTo("ROL_USUARIO_ACTUALIZADO");
            assertThat(registro.actorId()).isEqualTo(actor);
            assertThat(registro.traceId()).isEqualTo(trace);
        });

        mockMvc.perform(get(ROLES).header("Authorization", "Bearer " + token("ADMIN", actor)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.nombre=='LEGAL')]", org.hamcrest.Matchers.hasSize(1)));
    }

    @Test
    void rolInexistenteDevuelve400() throws Exception {
        UUID usuario = UUID.randomUUID();
        enMemoria().registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        mockMvc.perform(put("/api/v1/admin/usuarios/" + usuario + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"SUPERADMIN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
    }

    @Test
    void usuarioInexistenteDevuelve404() throws Exception {
        mockMvc.perform(put("/api/v1/admin/usuarios/" + UUID.randomUUID() + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"LEGAL\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("USUARIO_NO_ENCONTRADO"));
    }

    @Test
    void cambiarRolPropioDevuelve409() throws Exception {
        UUID actor = UUID.randomUUID();
        enMemoria().registrarUsuario(actor, "ADMIN", "ACTIVO");
        enMemoria().registrarUsuario(UUID.randomUUID(), "ADMIN", "ACTIVO");

        mockMvc.perform(put("/api/v1/admin/usuarios/" + actor + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"LEGAL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("CAMBIO_ROL_PROPIO"));
    }

    @Test
    void dejarSinAdministradoresDevuelve409() throws Exception {
        UUID unicoAdmin = UUID.randomUUID();
        enMemoria().registrarUsuario(unicoAdmin, "ADMIN", "ACTIVO");

        mockMvc.perform(put("/api/v1/admin/usuarios/" + unicoAdmin + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"LEGAL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("ULTIMO_ADMINISTRADOR"));
    }

    @Test
    void asignarComisionistaSinCertificacionDevuelve400() throws Exception {
        UUID usuario = UUID.randomUUID();
        enMemoria().registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        mockMvc.perform(put("/api/v1/admin/usuarios/" + usuario + "/rol")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"COMISIONISTA\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
    }

    @Test
    void certificacionSeApruebaYApareceEnLaLista() throws Exception {
        UUID usuario = UUID.randomUUID();
        String licencia = "LIC-" + UUID.randomUUID();
        enMemoria().registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");

        mockMvc.perform(put(COMISIONISTAS + "/" + usuario + "/certificacion")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"numeroLicencia\":\"" + licencia + "\","
                                + "\"entidadCertificadora\":\"AMV\","
                                + "\"certificadoDesde\":\"2025-01-01\","
                                + "\"certificadoHasta\":\"2027-12-31\","
                                + "\"activo\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.numeroLicencia").value(licencia))
                .andExpect(jsonPath("$.activo").value(true));

        mockMvc.perform(get(COMISIONISTAS).header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.numeroLicencia=='" + licencia + "')]",
                        org.hamcrest.Matchers.hasSize(1)));

        assertThat(registros()).extracting(RegistroAuditoria::accion)
                .contains("CERTIFICACION_COMISIONISTA_ACTUALIZADA");
    }

    @Test
    void licenciaDuplicadaDevuelve409() throws Exception {
        String licencia = "LIC-" + UUID.randomUUID();
        String cuerpo = "{\"numeroLicencia\":\"" + licencia + "\","
                + "\"entidadCertificadora\":\"AMV\","
                + "\"certificadoDesde\":\"2025-01-01\","
                + "\"activo\":false}";

        for (int i = 0; i < 2; i++) {
            UUID usuario = UUID.randomUUID();
            enMemoria().registrarUsuario(usuario, "INVERSIONISTA", "ACTIVO");
            MockHttpServletRequestBuilder peticion = put(COMISIONISTAS + "/" + usuario + "/certificacion")
                    .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(cuerpo);
            if (i == 0) {
                mockMvc.perform(peticion).andExpect(status().isOk());
            } else {
                mockMvc.perform(peticion)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.codigo").value("LICENCIA_COMISIONISTA_DUPLICADA"));
            }
        }
    }

    @Test
    void parametroActualizadoSeVeEnLaConsultaPosterior() throws Exception {
        try {
            mockMvc.perform(put(PARAMETROS + "/comision.porcentaje")
                            .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"valor\":\"2.50\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.valor").value("2.50"));

            mockMvc.perform(get(PARAMETROS).header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].clave").value("comision.porcentaje"))
                    .andExpect(jsonPath("$[0].valor").value("2.50"));
        } finally {
            enMemoria().actualizarParametro("comision.porcentaje", "2.00",
                    "Porcentaje de comisión sobre el total de la transacción");
        }
    }

    @Test
    void parametroInvalidoDevuelve400YDesconocido404() throws Exception {
        mockMvc.perform(put(PARAMETROS + "/comision.porcentaje")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":\"120\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));

        mockMvc.perform(put(PARAMETROS + "/comision.desconocida")
                        .header("Authorization", "Bearer " + token("ADMIN", UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":\"1.00\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("PARAMETRO_SISTEMA_NO_ENCONTRADO"));
    }

    private List<MockHttpServletRequestBuilder> peticiones(UUID usuario) {
        return List.of(
                get(ROLES),
                get("/api/v1/admin/usuarios"),
                put("/api/v1/admin/usuarios/" + usuario + "/rol")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"INVERSIONISTA\"}"),
                get(COMISIONISTAS),
                put(COMISIONISTAS + "/" + usuario + "/certificacion")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"numeroLicencia\":\"LIC-" + UUID.randomUUID() + "\","
                                + "\"entidadCertificadora\":\"AMV\","
                                + "\"certificadoDesde\":\"2025-01-01\","
                                + "\"activo\":false}"),
                get(PARAMETROS),
                put(PARAMETROS + "/comision.reparto.plataforma")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":\"60.00\"}"));
    }

    private AdministracionEnMemoriaAdapter enMemoria() {
        return (AdministracionEnMemoriaAdapter) repositorio;
    }

    private List<RegistroAuditoria> registros() {
        return ((AuditoriaEnMemoriaAdapter) registroAuditoria).registros();
    }

    private String token(String rol, UUID sujeto) {
        Instant ahora = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(authProperties.getJwt().getEmisor())
                .subject(sujeto.toString())
                .issuedAt(ahora.minusSeconds(10))
                .expiresAt(ahora.plusSeconds(900))
                .claim("rol", rol)
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
}
