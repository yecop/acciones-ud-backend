package co.edu.udistrital.accionesud.administracion.application.service;

import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudCertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudParametroSistema;
import co.edu.udistrital.accionesud.administracion.application.dto.SolicitudRolUsuario;
import co.edu.udistrital.accionesud.administracion.application.dto.UsuarioConRol;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarCertificacionesUseCase;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarParametrosUseCase;
import co.edu.udistrital.accionesud.administracion.application.port.in.AdministrarRolesUseCase;
import co.edu.udistrital.accionesud.administracion.domain.exception.CambioRolPropioException;
import co.edu.udistrital.accionesud.administracion.domain.exception.LicenciaComisionistaDuplicadaException;
import co.edu.udistrital.accionesud.administracion.domain.exception.ParametroSistemaNoEncontradoException;
import co.edu.udistrital.accionesud.administracion.domain.exception.UltimoAdministradorException;
import co.edu.udistrital.accionesud.administracion.domain.exception.UsuarioNoEncontradoException;
import co.edu.udistrital.accionesud.administracion.domain.model.CertificacionComisionista;
import co.edu.udistrital.accionesud.administracion.domain.model.ParametroSistema;
import co.edu.udistrital.accionesud.administracion.domain.model.Rol;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministrado;
import co.edu.udistrital.accionesud.administracion.domain.model.UsuarioAdministradoResumen;
import co.edu.udistrital.accionesud.administracion.domain.port.out.AdministracionRepositoryPort;
import co.edu.udistrital.accionesud.shared.application.port.out.AvisoCambioParametrosPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Administración de roles, certificaciones y parámetros de negocio.
 *
 * <p>Valida antes de escribir y ejecuta cada cambio junto con su auditoría dentro de la misma
 * transacción. El actor y el {@code traceId} llegan a la auditoría compartida; este servicio no
 * depende de Spring ni de infraestructura.</p>
 */
public final class AdministracionService
        implements AdministrarRolesUseCase, AdministrarCertificacionesUseCase, AdministrarParametrosUseCase {

    static final String ROL_ADMIN = "ADMIN";
    static final String ROL_COMISIONISTA = "COMISIONISTA";

    private static final int MAX_LICENCIA = 80;
    private static final int MAX_ENTIDAD = 120;
    private static final int MAX_VALOR = 100;
    private static final int MAX_DESCRIPCION = 200;
    private static final BigDecimal CIEN = new BigDecimal("100");

    private final AdministracionRepositoryPort repositorio;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;
    private final AvisoCambioParametrosPort avisoParametros;
    private final Clock reloj;

    public AdministracionService(AdministracionRepositoryPort repositorio,
                                 TransaccionPort transaccion,
                                 RegistradorAuditoria auditoria,
                                 AvisoCambioParametrosPort avisoParametros,
                                 Clock reloj) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.avisoParametros = Objects.requireNonNull(avisoParametros);
        this.reloj = Objects.requireNonNull(reloj);
    }

    // ------------------------------------------------------------------ roles

    @Override
    public List<Rol> listarRoles() {
        return repositorio.listarRoles();
    }

    @Override
    public List<UsuarioAdministradoResumen> listarUsuarios() {
        return repositorio.listarUsuarios();
    }

    @Override
    public UsuarioConRol cambiarRol(UUID usuarioId, SolicitudRolUsuario solicitud, UUID actorId) {
        Objects.requireNonNull(usuarioId, "El usuario es obligatorio");
        String solicitado = solicitud == null ? "" : normalizar(solicitud.rol());
        if (solicitado.isEmpty()) {
            throw new ValidacionException("rol", "El rol es obligatorio");
        }
        return transaccion.enTransaccion(() -> {
            UsuarioAdministrado usuario = repositorio.buscarUsuario(usuarioId)
                    .orElseThrow(() -> new UsuarioNoEncontradoException(usuarioId));
            Rol destino = repositorio.buscarRol(solicitado)
                    .orElseThrow(() -> new ValidacionException("rol", "El rol '" + solicitado + "' no existe"));

            // Repetir el mismo rol no cambia nada: se responde sin auditar una escritura inexistente.
            if (usuario.tieneRol(destino.nombre())) {
                return new UsuarioConRol(usuarioId, destino.nombre());
            }
            if (actorId != null && actorId.equals(usuarioId)) {
                throw new CambioRolPropioException();
            }
            if (!usuario.activo()) {
                throw new ValidacionException("usuarioId", "Solo se puede cambiar el rol de un usuario ACTIVO");
            }
            if (ROL_COMISIONISTA.equals(destino.nombre())) {
                CertificacionComisionista certificacion = repositorio.buscarComisionista(usuarioId)
                        .orElseThrow(() -> new ValidacionException("rol",
                                "Antes de asignar COMISIONISTA debe aprobarse su certificación"));
                if (!certificacion.habilitadoEn(LocalDate.now(reloj))) {
                    throw new ValidacionException("rol", "La certificación del comisionista no está vigente");
                }
            }
            if (usuario.tieneRol(ROL_ADMIN)
                    && !ROL_ADMIN.equals(destino.nombre())
                    && repositorio.bloquearYContarOtrosAdministradoresActivos(usuarioId) == 0) {
                throw new UltimoAdministradorException();
            }

            // Al retirar COMISIONISTA se desactiva la certificación para revocar el acceso de inmediato.
            CertificacionComisionista aDesactivar = usuario.tieneRol(ROL_COMISIONISTA)
                    && !ROL_COMISIONISTA.equals(destino.nombre())
                    ? repositorio.buscarComisionista(usuarioId)
                            .filter(CertificacionComisionista::activo)
                            .map(actual -> new CertificacionComisionista(actual.usuarioId(),
                                    actual.numeroLicencia(), actual.entidadCertificadora(),
                                    actual.certificadoDesde(), actual.certificadoHasta(), false))
                            .orElse(null)
                    : null;

            repositorio.actualizarRol(usuarioId, destino.id());
            Map<String, String> detalle = new LinkedHashMap<>();
            detalle.put("rolAnterior", usuario.rol());
            detalle.put("rolNuevo", destino.nombre());
            if (aDesactivar != null) {
                repositorio.guardarCertificacion(aDesactivar);
                detalle.put("certificacionDesactivada", "true");
            }
            auditoria.exitoso(actorId, "ROL_USUARIO_ACTUALIZADO", "USUARIO", usuarioId.toString(), detalle);
            return new UsuarioConRol(usuarioId, destino.nombre());
        });
    }

    // -------------------------------------------------------- certificaciones

    @Override
    public List<CertificacionComisionista> listarComisionistas() {
        return repositorio.listarComisionistas();
    }

    @Override
    public CertificacionComisionista aprobar(UUID usuarioId,
                                             SolicitudCertificacionComisionista solicitud,
                                             UUID actorId) {
        Objects.requireNonNull(usuarioId, "El usuario es obligatorio");
        if (solicitud == null) {
            throw new ValidacionException("certificacion", "La certificación es obligatoria");
        }
        repositorio.buscarUsuario(usuarioId).orElseThrow(() -> new UsuarioNoEncontradoException(usuarioId));

        String licencia = validarTexto(solicitud.numeroLicencia(), "numeroLicencia", MAX_LICENCIA);
        String entidad = validarTexto(solicitud.entidadCertificadora(), "entidadCertificadora", MAX_ENTIDAD);
        LocalDate desde = parsearFecha(solicitud.certificadoDesde(), "certificadoDesde", false);
        LocalDate hasta = parsearFecha(solicitud.certificadoHasta(), "certificadoHasta", true);
        if (hasta != null && hasta.isBefore(desde)) {
            throw new ValidacionException("certificadoHasta",
                    "La certificación no puede vencer antes de su fecha de inicio");
        }
        if (solicitud.activo() == null) {
            throw new ValidacionException("activo", "Debe indicarse si la certificación queda activa");
        }
        boolean activo = solicitud.activo();
        if (activo) {
            LocalDate hoy = LocalDate.now(reloj);
            if (desde.isAfter(hoy)) {
                throw new ValidacionException("certificadoDesde",
                        "No se puede activar una certificación que aún no inicia");
            }
            if (hasta != null && hasta.isBefore(hoy)) {
                throw new ValidacionException("certificadoHasta",
                        "No se puede activar una certificación vencida");
            }
        }
        if (repositorio.existeLicencia(licencia, usuarioId)) {
            throw new LicenciaComisionistaDuplicadaException(licencia);
        }

        CertificacionComisionista certificacion = new CertificacionComisionista(
                usuarioId, licencia, entidad, desde, hasta, activo);
        return transaccion.enTransaccion(() -> {
            repositorio.guardarCertificacion(certificacion);
            auditoria.exitoso(actorId, "CERTIFICACION_COMISIONISTA_ACTUALIZADA", "COMISIONISTA",
                    usuarioId.toString(), Map.of(
                            "numeroLicencia", licencia,
                            "entidadCertificadora", entidad,
                            "certificadoDesde", desde.toString(),
                            "certificadoHasta", hasta == null ? "" : hasta.toString(),
                            "activo", Boolean.toString(activo)));
            return certificacion;
        });
    }

    // ------------------------------------------------------------- parámetros

    @Override
    public List<ParametroSistema> listar() {
        return repositorio.listarParametros();
    }

    @Override
    public ParametroSistema actualizar(String claveValor, SolicitudParametroSistema solicitud, UUID actorId) {
        String clave = claveValor == null ? "" : claveValor.strip();
        if (clave.isEmpty()) {
            throw new ValidacionException("clave", "La clave del parámetro es obligatoria");
        }
        ParametroSistema actual = repositorio.buscarParametro(clave)
                .orElseThrow(() -> new ParametroSistemaNoEncontradoException(clave));
        if (solicitud == null) {
            throw new ValidacionException("valor", "El valor es obligatorio");
        }
        String valor = validarValor(clave, solicitud.valor());
        String descripcion = solicitud.descripcion() == null
                ? actual.descripcion()
                : validarDescripcion(solicitud.descripcion());

        if (actual.mismoValor(valor, descripcion)) {
            return actual;
        }

        return transaccion.enTransaccion(() -> {
            repositorio.actualizarParametro(clave, valor, descripcion);
            avisoParametros.parametroActualizado(clave);
            auditoria.exitoso(actorId, "PARAMETRO_SISTEMA_ACTUALIZADO", "PARAMETRO_SISTEMA", clave,
                    Map.of("valorAnterior", actual.valor() == null ? "" : actual.valor(),
                            "valorNuevo", valor));
            return new ParametroSistema(clave, valor, descripcion);
        });
    }

    private String validarValor(String clave, String valor) {
        String texto = validarTexto(valor, "valor", MAX_VALOR);
        if (!clave.startsWith("comision.")) {
            return texto;
        }
        BigDecimal numero;
        try {
            numero = new BigDecimal(texto);
        } catch (NumberFormatException ex) {
            throw new ValidacionException("valor", "El valor del parámetro debe ser numérico");
        }
        if (numero.compareTo(BigDecimal.ZERO) < 0 || numero.compareTo(CIEN) > 0) {
            throw new ValidacionException("valor", "El porcentaje debe estar entre 0 y 100");
        }
        if (numero.stripTrailingZeros().scale() > 2) {
            throw new ValidacionException("valor", "El porcentaje admite como máximo dos decimales");
        }
        return numero.setScale(2).toPlainString();
    }

    private String validarDescripcion(String valor) {
        String texto = valor == null ? "" : valor.strip();
        if (texto.length() > MAX_DESCRIPCION) {
            throw new ValidacionException("descripcion",
                    "La descripción no puede superar " + MAX_DESCRIPCION + " caracteres");
        }
        return texto.isEmpty() ? null : texto;
    }

    private String validarTexto(String valor, String campo, int maximo) {
        String texto = valor == null ? "" : valor.strip();
        if (texto.isEmpty()) {
            throw new ValidacionException(campo, "El campo es obligatorio");
        }
        if (texto.length() > maximo) {
            throw new ValidacionException(campo, "El campo no puede superar " + maximo + " caracteres");
        }
        return texto;
    }

    private LocalDate parsearFecha(String valor, String campo, boolean opcional) {
        String fecha = valor == null ? "" : valor.strip();
        if (fecha.isEmpty()) {
            if (opcional) {
                return null;
            }
            throw new ValidacionException(campo, "La fecha es obligatoria en formato yyyy-MM-dd");
        }
        try {
            return LocalDate.parse(fecha);
        } catch (DateTimeParseException ex) {
            throw new ValidacionException(campo, "La fecha debe estar en formato ISO yyyy-MM-dd");
        }
    }

    private String normalizar(String valor) {
        return valor == null ? "" : valor.strip().toUpperCase(Locale.ROOT);
    }
}
