package co.edu.udistrital.accionesud.suscripciones.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.ErrorResponse;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.ErrorResponseFactory;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoConfiguradaException;
import co.edu.udistrital.accionesud.suscripciones.domain.exception.PasarelaSuscripcionesNoDisponibleException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;
import java.util.Map;

/** 502 {@code PASARELA_NO_DISPONIBLE} y 503 {@code PASARELA_NO_CONFIGURADA}, igual que en las recargas. */
@RestControllerAdvice(assignableTypes = SuscripcionesController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SuscripcionesExceptionHandler {

    private final ErrorResponseFactory factory;

    public SuscripcionesExceptionHandler(ErrorResponseFactory factory) {
        this.factory = factory;
    }

    @ExceptionHandler(PasarelaSuscripcionesNoDisponibleException.class)
    public ResponseEntity<ErrorResponse> noDisponible(PasarelaSuscripcionesNoDisponibleException ex,
                                                      HttpServletRequest request) {
        return responder(HttpStatus.BAD_GATEWAY, ex.getCodigo(), ex.getMessage(), request);
    }

    @ExceptionHandler(PasarelaSuscripcionesNoConfiguradaException.class)
    public ResponseEntity<ErrorResponse> noConfigurada(PasarelaSuscripcionesNoConfiguradaException ex,
                                                       HttpServletRequest request) {
        return responder(HttpStatus.SERVICE_UNAVAILABLE, ex.getCodigo(), ex.getMessage(), request);
    }

    private ResponseEntity<ErrorResponse> responder(HttpStatus status, String codigo, String mensaje,
                                                    HttpServletRequest request) {
        return ResponseEntity.status(status).body(factory.crear(request, status, codigo, mensaje, List.of(), Map.of()));
    }
}
