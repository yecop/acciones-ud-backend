package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import co.edu.udistrital.accionesud.suscripciones.application.port.in.GestionarSuscripcionUseCase;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto.CheckoutRequest;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto.CheckoutResponse;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto.PlanResponse;
import co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto.SuscripcionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Suscripción premium del inversionista (SCRUM-54). */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/suscripciones")
@PreAuthorize("hasRole('INVERSIONISTA')")
@Tag(name = "Suscripciones", description = "Planes y suscripción premium con Stripe")
public class SuscripcionesController {

    private final GestionarSuscripcionUseCase suscripciones;
    private final IdentificarUsuarioUseCase identificar;

    public SuscripcionesController(GestionarSuscripcionUseCase suscripciones, IdentificarUsuarioUseCase identificar) {
        this.suscripciones = suscripciones;
        this.identificar = identificar;
    }

    @GetMapping("/planes")
    @Operation(summary = "Planes premium disponibles")
    public List<PlanResponse> planes() {
        return suscripciones.planes().stream().map(PlanResponse::desde).toList();
    }

    @GetMapping("/actual")
    @Operation(summary = "Suscripción más reciente, o estado BASICA si nunca tuvo una")
    public SuscripcionResponse actual(Authentication autenticacion) {
        return suscripciones.actual(usuario(autenticacion)).map(SuscripcionResponse::desde)
                .orElseGet(SuscripcionResponse::basica);
    }

    @PostMapping("/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Crea la sesión de Stripe Checkout; se activa cuando Stripe confirma el pago")
    public CheckoutResponse pagar(Authentication autenticacion, @Valid @RequestBody CheckoutRequest solicitud) {
        return CheckoutResponse.desde(suscripciones.iniciarPago(usuario(autenticacion), solicitud.planId()));
    }

    @DeleteMapping("/actual")
    @Operation(summary = "Cancela la suscripción vigente, también en Stripe")
    public SuscripcionResponse cancelar(Authentication autenticacion) {
        return suscripciones.cancelar(usuario(autenticacion)).map(SuscripcionResponse::desde)
                .orElseGet(SuscripcionResponse::basica);
    }

    private UUID usuario(Authentication autenticacion) {
        return identificar.identificar(autenticacion.getName());
    }
}
