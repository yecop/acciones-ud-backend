package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import co.edu.udistrital.accionesud.seguimiento.application.port.in.GestionarAlertasUseCase;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto.SeguimientoDtos.AlertaResponse;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto.SeguimientoDtos.CambiarEstadoRequest;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto.SeguimientoDtos.CrearAlertaRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Alertas de precio del inversionista premium (SCRUM-55); sin premium responde 403 FUNCION_PREMIUM. */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/alertas")
@PreAuthorize("hasRole('INVERSIONISTA')")
@Tag(name = "Premium")
public class AlertasController {

    private final GestionarAlertasUseCase alertas;
    private final IdentificarUsuarioUseCase identificar;

    public AlertasController(GestionarAlertasUseCase alertas, IdentificarUsuarioUseCase identificar) {
        this.alertas = alertas;
        this.identificar = identificar;
    }

    @GetMapping
    @Operation(summary = "Alertas activas e inactivas (las disparadas quedan inactivas)")
    public List<AlertaResponse> listar(Authentication autenticacion) {
        return alertas.listarAlertas(usuario(autenticacion)).stream().map(AlertaResponse::desde).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Crea una alerta POR_ENCIMA o POR_DEBAJO de un precio")
    public AlertaResponse crear(Authentication autenticacion, @Valid @RequestBody CrearAlertaRequest solicitud) {
        return AlertaResponse.desde(alertas.crear(usuario(autenticacion), solicitud.ticker(), solicitud.condicion(),
                solicitud.precioObjetivo()));
    }

    @DeleteMapping("/{alertaId}")
    @Operation(summary = "Desactiva la alerta sin borrarla")
    public AlertaResponse eliminar(Authentication autenticacion, @PathVariable UUID alertaId) {
        return AlertaResponse.desde(alertas.cambiarEstadoAlerta(usuario(autenticacion), alertaId, false));
    }

    @PatchMapping("/{alertaId}")
    @Operation(summary = "Reactiva (activa=true) o desactiva (activa=false)")
    public AlertaResponse cambiar(Authentication autenticacion, @PathVariable UUID alertaId,
                                  @Valid @RequestBody CambiarEstadoRequest solicitud) {
        return AlertaResponse.desde(alertas.cambiarEstadoAlerta(usuario(autenticacion), alertaId, solicitud.activa()));
    }

    private UUID usuario(Authentication autenticacion) {
        return identificar.identificar(autenticacion.getName());
    }
}
