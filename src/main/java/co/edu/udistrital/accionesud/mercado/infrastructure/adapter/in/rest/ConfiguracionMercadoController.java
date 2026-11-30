package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.mercado.application.dto.ResultadoConfiguracionMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudFeriadoMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudHorarioMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudRestriccionMercado;
import co.edu.udistrital.accionesud.mercado.application.port.in.GestionarConfiguracionMercadoUseCase;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto.FeriadoMercadoRequest;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto.HorarioMercadoRequest;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest.dto.RestriccionMercadoRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Operaciones protegidas para editar horarios, feriados y restricciones vigentes.
 *
 * <p>Bajo {@code /api/v1/admin/**}, que {@code SecurityConfig} ya restringe a {@code ADMIN};
 * {@code @PreAuthorize} añade la barrera en cada método. El controlador está disponible también
 * en el perfil {@code test} para poder verificar autorización y persistencia con MockMvc.</p>
 */
@RestController
@RequestMapping("/api/v1/admin/mercados")
@Tag(name = "Configuración de mercados", description = "Horarios, feriados y restricciones (solo ADMIN)")
public class ConfiguracionMercadoController {

    private final GestionarConfiguracionMercadoUseCase gestionar;

    public ConfiguracionMercadoController(GestionarConfiguracionMercadoUseCase gestionar) {
        this.gestionar = gestionar;
    }

    @PutMapping("/{codigo}/horario")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Actualiza la zona IANA y la ventana diaria de operación")
    public ResponseEntity<ResultadoConfiguracionMercado> actualizarHorario(
            @PathVariable String codigo,
            @RequestBody HorarioMercadoRequest cuerpo,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(gestionar.actualizarHorario(
                new SolicitudHorarioMercado(codigo, cuerpo.zonaHoraria(),
                        cuerpo.horaApertura(), cuerpo.horaCierre()), actor(jwt)));
    }

    @PostMapping("/{codigo}/feriados")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Da de alta o actualiza un feriado del mercado")
    public ResponseEntity<ResultadoConfiguracionMercado> agregarFeriado(
            @PathVariable String codigo,
            @RequestBody FeriadoMercadoRequest cuerpo,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED).body(gestionar.agregarFeriado(
                new SolicitudFeriadoMercado(codigo, cuerpo.fecha(), cuerpo.descripcion()), actor(jwt)));
    }

    @DeleteMapping("/{codigo}/feriados/{fecha}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Elimina un feriado del mercado")
    public ResponseEntity<ResultadoConfiguracionMercado> eliminarFeriado(
            @PathVariable String codigo,
            @PathVariable String fecha,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(gestionar.eliminarFeriado(codigo, fecha, actor(jwt)));
    }

    @PostMapping("/{codigo}/restricciones")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Da de alta una restricción vigente en una ventana UTC")
    public ResponseEntity<ResultadoConfiguracionMercado> agregarRestriccion(
            @PathVariable String codigo,
            @RequestBody RestriccionMercadoRequest cuerpo,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED).body(gestionar.agregarRestriccion(
                new SolicitudRestriccionMercado(codigo, cuerpo.motivo(),
                        cuerpo.iniciaEn(), cuerpo.terminaEn()), actor(jwt)));
    }

    @DeleteMapping("/{codigo}/restricciones/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Desactiva una restricción conservando su histórico")
    public ResponseEntity<ResultadoConfiguracionMercado> desactivarRestriccion(
            @PathVariable String codigo,
            @PathVariable String id,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(gestionar.desactivarRestriccion(codigo, id, actor(jwt)));
    }

    /** El actor de auditoría es el {@code sub} del JWT; con {@code .roles()} de test no hay JWT. */
    private UUID actor(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            return null;
        }
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
