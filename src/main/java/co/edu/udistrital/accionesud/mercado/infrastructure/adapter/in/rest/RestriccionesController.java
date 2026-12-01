package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.mercado.application.port.in.ConsultarRestriccionesUseCase;
import co.edu.udistrital.accionesud.mercado.domain.model.RestriccionMercadoListado;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Consulta administrativa de todas las restricciones registradas en los mercados. */
@RestController
@RequestMapping("/api/v1/restricciones")
@Tag(name = "Restricciones de mercado", description = "Consulta de restricciones (roles ADMIN y LEGAL)")
public class RestriccionesController {

    private final ConsultarRestriccionesUseCase consulta;

    public RestriccionesController(ConsultarRestriccionesUseCase consulta) {
        this.consulta = consulta;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'LEGAL')")
    @Operation(summary = "Lista las restricciones de mercado, activas e inactivas")
    public List<RestriccionMercadoListado> listar() {
        return consulta.listarTodas();
    }
}
