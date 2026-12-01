package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.ordenes.domain.exception.MercadoCerradoException;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.ErrorResponse;
import co.edu.udistrital.accionesud.shared.infrastructure.adapter.in.rest.error.ErrorResponseFactory;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errores específicos del flujo de creación de órdenes. */
@RestControllerAdvice(assignableTypes = OrdenesController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OrdenesExceptionHandler {
    private final ErrorResponseFactory factory;

    public OrdenesExceptionHandler(ErrorResponseFactory factory) { this.factory = factory; }

    @ExceptionHandler(MercadoCerradoException.class)
    public ResponseEntity<ErrorResponse> mercadoCerrado(MercadoCerradoException ex, HttpServletRequest request) {
        Map<String, Object> datos = new LinkedHashMap<>();
        if (ex.getProximaApertura() != null) datos.put("proximaApertura", ex.getProximaApertura());
        ErrorResponse error = factory.crear(request, HttpStatus.CONFLICT, ex.getCodigo(), ex.getMessage(), List.of(), datos);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }
}
