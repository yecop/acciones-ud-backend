package co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.perfil.application.port.in.IdentificarUsuarioUseCase;
import co.edu.udistrital.accionesud.seguimiento.application.port.in.GestionarWatchlistUseCase;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto.SeguimientoDtos.AgregarElementoRequest;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto.SeguimientoDtos.CambiarEstadoRequest;
import co.edu.udistrital.accionesud.seguimiento.infrastructure.adapter.in.rest.dto.SeguimientoDtos.ElementoResponse;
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

/** Watchlist del inversionista premium (SCRUM-55); sin premium responde 403 FUNCION_PREMIUM. */
@Profile("!test")
@RestController
@RequestMapping("/api/v1/watchlist")
@PreAuthorize("hasRole('INVERSIONISTA')")
@Tag(name = "Premium", description = "Watchlist y alertas de precio")
public class WatchlistController {

    private final GestionarWatchlistUseCase watchlist;
    private final IdentificarUsuarioUseCase identificar;

    public WatchlistController(GestionarWatchlistUseCase watchlist, IdentificarUsuarioUseCase identificar) {
        this.watchlist = watchlist;
        this.identificar = identificar;
    }

    @GetMapping
    @Operation(summary = "Elementos activos y eliminados")
    public List<ElementoResponse> listar(Authentication autenticacion) {
        return watchlist.listarWatchlist(usuario(autenticacion)).stream().map(ElementoResponse::desde).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Agrega una acción; 409 si ya está activa o eliminada")
    public ElementoResponse agregar(Authentication autenticacion, @Valid @RequestBody AgregarElementoRequest solicitud) {
        return ElementoResponse.desde(watchlist.agregar(usuario(autenticacion), solicitud.ticker()));
    }

    @DeleteMapping("/{ticker}")
    @Operation(summary = "Elimina la acción sin borrarla, para poder reactivarla")
    public ElementoResponse eliminar(Authentication autenticacion, @PathVariable String ticker) {
        return ElementoResponse.desde(watchlist.cambiarEstadoElemento(usuario(autenticacion), ticker, false));
    }

    @PatchMapping("/{ticker}")
    @Operation(summary = "Reactiva (activa=true) o elimina (activa=false)")
    public ElementoResponse cambiar(Authentication autenticacion, @PathVariable String ticker,
                                    @Valid @RequestBody CambiarEstadoRequest solicitud) {
        return ElementoResponse.desde(watchlist.cambiarEstadoElemento(usuario(autenticacion), ticker,
                solicitud.activa()));
    }

    private UUID usuario(Authentication autenticacion) {
        return identificar.identificar(autenticacion.getName());
    }
}
