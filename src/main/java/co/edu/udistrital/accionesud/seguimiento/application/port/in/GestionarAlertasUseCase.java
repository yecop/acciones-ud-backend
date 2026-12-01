package co.edu.udistrital.accionesud.seguimiento.application.port.in;

import co.edu.udistrital.accionesud.seguimiento.domain.model.AlertaPrecio;
import co.edu.udistrital.accionesud.seguimiento.domain.model.CondicionAlerta;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Alertas de precio del inversionista premium (SCRUM-55). Todas las operaciones exigen premium. */
public interface GestionarAlertasUseCase {

    List<AlertaPrecio> listarAlertas(UUID inversionistaId);

    AlertaPrecio crear(UUID inversionistaId, String ticker, CondicionAlerta condicion, BigDecimal umbral);

    /** Desactiva ({@code false}) o reactiva ({@code true}); reactivar vuelve a armar una alerta disparada. */
    AlertaPrecio cambiarEstadoAlerta(UUID inversionistaId, UUID alertaId, boolean activa);
}
