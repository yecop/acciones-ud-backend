package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.ordenes.domain.model.LadoOrden;
import co.edu.udistrital.accionesud.shared.domain.model.TipoOrden;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public record CrearOrdenRequest(@NotBlank @Size(max = 12) String ticker,
                                @NotNull LadoOrden lado,
                                @NotNull TipoOrden tipo,
                                @Min(1) int cantidad,
                                BigDecimal precioLimite,
                                BigDecimal precioStop,
                                UUID inversionistaId,
                                Boolean confirmarEncolamiento) { }
