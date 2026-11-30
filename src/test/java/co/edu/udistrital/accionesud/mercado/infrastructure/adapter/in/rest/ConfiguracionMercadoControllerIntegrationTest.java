package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.auth.infrastructure.config.AuthProperties;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudFeriadoMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudHorarioMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudRestriccionMercado;
import co.edu.udistrital.accionesud.mercado.application.port.in.GestionarConfiguracionMercadoUseCase;
import co.edu.udistrital.accionesud.mercado.domain.exception.ConfiguracionMercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.port.out.MercadoCatalogoPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.RelojPort;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.catalogo.MercadoCatalogoAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP y visibilidad posterior de las operaciones admin de configuración. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConfiguracionMercadoControllerIntegrationTest {

    private static final String BASE = "/api/v1/admin/mercados/NYSE";
    private static final Instant INSTANTE_FIJO =
            ZonedDateTime.of(2026, 1, 5, 11, 0, 0, 0, ZoneId.of("America/New_York")).toInstant();

    @TestConfiguration
    static class RelojFijoConfig {
        @Bean
        @Primary
        RelojPort relojFijo() {
            return () -> INSTANTE_FIJO;
        }
    }

    @Autowired MockMvc mockMvc;
    @Autowired MercadoCatalogoPort catalogo;
    @Autowired GestionarConfiguracionMercadoUseCase gestionar;
    @Autowired JwtEncoder jwtEncoder;
    @Autowired AuthProperties authProperties;

    private final List<UUID> restriccionesCreadas = new ArrayList<>();
    private final List<String> feriadosCreados = new ArrayList<>();

    @BeforeEach
    @AfterEach
    void restaurarEstado() {
        restriccionesCreadas.forEach(id -> sinError(() ->
                gestionar.desactivarRestriccion("NYSE", id.toString(), null)));
        restriccionesCreadas.clear();
        feriadosCreados.forEach(fecha -> sinError(() ->
                gestionar.eliminarFeriado("NYSE", fecha, null)));
        feriadosCreados.clear();
        gestionar.actualizarHorario(
                new SolicitudHorarioMercado("NYSE", "America/New_York", "09:30", "16:00"), null);
    }

    /** La limpieza tolera recursos que la propia prueba ya dio de baja. */
    private void sinError(Runnable accion) {
        try {
            accion.run();
        } catch (ConfiguracionMercadoNoEncontradoException ignorado) {
            // Ya dado de baja.
        }
    }

    @Test
    void configuracionMercadoUsaAdaptadorEnMemoria() {
        assertThat(catalogo).isInstanceOf(MercadoCatalogoAdapter.class);
    }

    @Test
    void operacionesRequierenRolAdmin() throws Exception {
        String feriado = "2026-02-16";
        gestionar.agregarFeriado(new SolicitudFeriadoMercado("NYSE", feriado, "Presidents Day"), null);
        feriadosCreados.add(feriado);
        String idRestriccion = gestionar.agregarRestriccion(new SolicitudRestriccionMercado(
                "NYSE", "Mantenimiento", "2026-01-05T15:00:00Z", "2026-01-05T17:00:00Z"), null)
                .entidadId();
        restriccionesCreadas.add(UUID.fromString(idRestriccion));

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(peticiones(idRestriccion, feriado).get(i))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.codigo").value("NO_AUTENTICADO"));
            mockMvc.perform(peticiones(idRestriccion, feriado).get(i)
                            .with(user(UUID.randomUUID().toString()).roles("INVERSIONISTA")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.codigo").value("ACCESO_DENEGADO"));

            String cuerpo = mockMvc.perform(peticiones(idRestriccion, feriado).get(i)
                            .header("Authorization", "Bearer " + token("ADMIN")))
                    .andExpect(status().is2xxSuccessful())
                    .andReturn().getResponse().getContentAsString();
            registrarCreado(i, cuerpo);
        }
    }

    /** Las peticiones admin que crean entidades quedan registradas para la limpieza. */
    private void registrarCreado(int indice, String cuerpo) throws Exception {
        if (cuerpo == null || cuerpo.isBlank()) {
            return;
        }
        com.fasterxml.jackson.databind.JsonNode json =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(cuerpo);
        String entidadId = json.path("entidadId").asText();
        if (entidadId.isBlank()) {
            return;
        }
        if (indice == 1) {
            feriadosCreados.add(entidadId);
        } else if (indice == 3) {
            restriccionesCreadas.add(UUID.fromString(entidadId));
        }
    }

    @Test
    void tokenSinRolAdminEsRechazado() throws Exception {
        mockMvc.perform(post(BASE + "/restricciones")
                        .header("Authorization", "Bearer " + token("INVERSIONISTA"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Mantenimiento\","
                                + "\"iniciaEn\":\"2026-01-05T15:00:00Z\","
                                + "\"terminaEn\":\"2026-01-05T17:00:00Z\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("ACCESO_DENEGADO"));
    }

    @Test
    void cambiosAdministrativosSeReflejanEnConsultasPosterior() throws Exception {
        mockMvc.perform(put(BASE + "/horario")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zonaHoraria\":\"Europe/London\","
                                + "\"horaApertura\":\"08:00\",\"horaCierre\":\"16:30\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operacion").value("HORARIO_ACTUALIZADO"));

        mockMvc.perform(get("/api/v1/mercados/NYSE/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zonaHoraria").value("Europe/London"))
                .andExpect(jsonPath("$.abierto").value(true));
        assertThat(catalogo.buscarPorCodigo(
                co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado.NYSE)
                .orElseThrow().horario().apertura()).isEqualTo(LocalTime.of(8, 0));
    }

    @Test
    void feriadoCreadoSePuedeConsultarYDarDeBaja() throws Exception {
        mockMvc.perform(post(BASE + "/feriados")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fecha\":\"2026-02-16\",\"descripcion\":\"Presidents Day\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.operacion").value("FERIADO_ALTA"));
        feriadosCreados.add("2026-02-16");

        mockMvc.perform(delete(BASE + "/feriados/2026-02-16")
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operacion").value("FERIADO_BAJA"));
        feriadosCreados.clear();
    }

    @Test
    void altaDeRestriccionRespondeConSuId() throws Exception {
        String cuerpo = """
                {"motivo":"Mantenimiento","iniciaEn":"2026-01-05T15:00:00Z",
                 "terminaEn":"2026-01-05T17:00:00Z"}
                """;

        String id = mockMvc.perform(post(BASE + "/restricciones")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(cuerpo))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.operacion").value("RESTRICCION_ALTA"))
                .andReturn().getResponse().getContentAsString();
        String entidadId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(id).path("entidadId").asText();
        assertThat(UUID.fromString(entidadId)).isNotNull();
        restriccionesCreadas.add(UUID.fromString(entidadId));

        mockMvc.perform(get("/api/v1/mercados/NYSE/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abierto").value(false))
                .andExpect(jsonPath("$.restricciones[?(@.codigo == 'RESTRICCION_MERCADO')]").exists());

        mockMvc.perform(delete(BASE + "/restricciones/" + entidadId)
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operacion").value("RESTRICCION_BAJA"));
    }

    @Test
    void mercadoDesconocidoDevuelve404() throws Exception {
        mockMvc.perform(put("/api/v1/admin/mercados/XXXX/horario")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zonaHoraria\":\"UTC\","
                                + "\"horaApertura\":\"09:00\",\"horaCierre\":\"17:00\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("MERCADO_NO_ENCONTRADO"));
    }

    @Test
    void zonaIanaInvalidaDevuelve400() throws Exception {
        mockMvc.perform(put(BASE + "/horario")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zonaHoraria\":\"Marte/Ciudad\","
                                + "\"horaApertura\":\"09:00\",\"horaCierre\":\"17:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
    }

    @Test
    void fechaInvalidaDevuelve400() throws Exception {
        mockMvc.perform(post(BASE + "/feriados")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fecha\":\"2026-13-45\",\"descripcion\":\"Inválido\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION_FALLIDA"));
    }

    @Test
    void bajaDeRecursoInexistenteDevuelve404() throws Exception {
        mockMvc.perform(delete(BASE + "/restricciones/" + UUID.randomUUID())
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("CONFIGURACION_MERCADO_NO_ENCONTRADO"));
        mockMvc.perform(delete(BASE + "/feriados/2026-03-03")
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("CONFIGURACION_MERCADO_NO_ENCONTRADO"));
    }

    @Test
    void bajaDeRestriccionDeOtroMercadoDevuelve404() throws Exception {
        String id = gestionar.agregarRestriccion(new SolicitudRestriccionMercado(
                "LSE", "Mantenimiento", "2026-01-05T15:00:00Z", "2026-01-05T17:00:00Z"), null)
                .entidadId();
        UUID deLse = UUID.fromString(id);
        restriccionesCreadas.add(deLse);

        // La limpieza genérica usa NYSE; se limpia LSE explícitamente al final de la prueba.
        mockMvc.perform(delete(BASE + "/restricciones/" + id)
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("CONFIGURACION_MERCADO_NO_ENCONTRADO"));
        gestionar.desactivarRestriccion("LSE", id, null);
        restriccionesCreadas.remove(deLse);
    }

    private List<MockHttpServletRequestBuilder> peticiones(String idRestriccion, String feriado) {
        return List.of(
                put(BASE + "/horario").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zonaHoraria\":\"UTC\",\"horaApertura\":\"09:00\","
                                + "\"horaCierre\":\"17:00\"}"),
                post(BASE + "/feriados").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fecha\":\"" + feriado + "\",\"descripcion\":\"Presidents Day\"}"),
                delete(BASE + "/feriados/" + feriado),
                post(BASE + "/restricciones").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Mantenimiento\","
                                + "\"iniciaEn\":\"2026-01-05T15:00:00Z\","
                                + "\"terminaEn\":\"2026-01-05T17:00:00Z\"}"),
                delete(BASE + "/restricciones/" + idRestriccion));
    }

    private String token(String rol) {
        Instant ahora = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(authProperties.getJwt().getEmisor())
                .subject(UUID.randomUUID().toString())
                .issuedAt(ahora.minusSeconds(10))
                .expiresAt(ahora.plusSeconds(900))
                .claim("rol", rol)
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
}
