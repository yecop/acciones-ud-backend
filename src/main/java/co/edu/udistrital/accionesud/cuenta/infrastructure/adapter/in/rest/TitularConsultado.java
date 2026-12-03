package co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest;

import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.domain.exception.AccesoDenegadoException;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resuelve de quién es la cuenta que se consulta: la propia, o la de un cliente con relación
 * vigente cuando quien consulta es un COMISIONISTA y envía {@code inversionistaId}.
 */
final class TitularConsultado {

    private TitularConsultado() {
    }

    /**
     * @param exigirCliente si es {@code true}, un comisionista debe indicar {@code inversionistaId}.
     */
    static UUID resolver(Authentication autenticacion, UUID inversionistaId, AccesoComisionistaPort acceso,
                         boolean exigirCliente) {
        UUID actor = usuarioId(autenticacion);
        if (esComisionista(autenticacion)) {
            if (inversionistaId == null) {
                if (exigirCliente) {
                    throw new ValidacionException("inversionistaId", "es obligatorio para un comisionista");
                }
                return actor;
            }
            acceso.exigirAcceso(actor, inversionistaId);
            return inversionistaId;
        }
        if (inversionistaId != null && !inversionistaId.equals(actor)) {
            throw new AccesoDenegadoException("Solo puedes consultar tu propia cuenta");
        }
        return actor;
    }

    static boolean esComisionista(Authentication autenticacion) {
        return autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_COMISIONISTA".equals(a.getAuthority()));
    }

    static UUID usuarioId(Authentication autenticacion) {
        try {
            return UUID.fromString(autenticacion.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "El token no identifica a un usuario");
        }
    }
}
