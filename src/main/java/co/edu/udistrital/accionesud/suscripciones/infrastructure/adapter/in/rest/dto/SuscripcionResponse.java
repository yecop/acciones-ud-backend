package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.suscripciones.domain.model.Suscripcion;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/** Sin suscripción la respuesta es solo {@code estado = BASICA}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SuscripcionResponse(UUID id, String estado, String planId, Instant iniciaEn, Instant terminaEn) {

    public static final String BASICA = "BASICA";

    public static SuscripcionResponse desde(Suscripcion s) {
        return new SuscripcionResponse(s.id(), s.estado().name(), s.plan().codigo(), s.iniciaEn(), s.terminaEn());
    }

    public static SuscripcionResponse basica() {
        return new SuscripcionResponse(null, BASICA, null, null, null);
    }
}
