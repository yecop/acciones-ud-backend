package co.edu.udistrital.accionesud.mercado.application.service;

import co.edu.udistrital.accionesud.mercado.application.dto.ResultadoConfiguracionMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudFeriadoMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudHorarioMercado;
import co.edu.udistrital.accionesud.mercado.application.dto.SolicitudRestriccionMercado;
import co.edu.udistrital.accionesud.mercado.application.port.in.GestionarConfiguracionMercadoUseCase;
import co.edu.udistrital.accionesud.mercado.domain.exception.ConfiguracionMercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.exception.MercadoNoEncontradoException;
import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.mercado.domain.port.out.ConfiguracionMercadoRepositoryPort;
import co.edu.udistrital.accionesud.mercado.domain.port.out.MercadoCatalogoPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso de la configuración administrable de mercados.
 *
 * <p>Valida antes de escribir, ejecuta escritura y auditoría dentro de la misma unidad de trabajo
 * y deja que el puerto de catálogo (sin caché) haga visible el cambio en la siguiente consulta.
 * No depende de Spring ni de infraestructura.</p>
 */
public final class ConfiguracionMercadoService implements GestionarConfiguracionMercadoUseCase {

    private static final int MAX_ZONA = 40;
    private static final int MAX_DESCRIPCION = 120;
    private static final int MAX_MOTIVO = 200;
    private static final DateTimeFormatter FORMATO_HORA = DateTimeFormatter.ofPattern("HH:mm")
            .withResolverStyle(ResolverStyle.STRICT);

    private final MercadoCatalogoPort catalogo;
    private final ConfiguracionMercadoRepositoryPort repositorio;
    private final TransaccionPort transaccion;
    private final RegistradorAuditoria auditoria;

    public ConfiguracionMercadoService(MercadoCatalogoPort catalogo,
                                       ConfiguracionMercadoRepositoryPort repositorio,
                                       TransaccionPort transaccion,
                                       RegistradorAuditoria auditoria) {
        this.catalogo = Objects.requireNonNull(catalogo);
        this.repositorio = Objects.requireNonNull(repositorio);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.auditoria = Objects.requireNonNull(auditoria);
    }

    @Override
    public ResultadoConfiguracionMercado actualizarHorario(SolicitudHorarioMercado solicitud,
                                                           UUID actorId) {
        Objects.requireNonNull(solicitud, "La solicitud es obligatoria");
        CodigoMercado codigo = parsearCodigo(solicitud.codigo());
        exigirMercado(codigo);
        String zona = validarZona(solicitud.zonaHoraria());
        LocalTime apertura = parsearHora(solicitud.horaApertura(), "horaApertura");
        LocalTime cierre = parsearHora(solicitud.horaCierre(), "horaCierre");
        if (!cierre.isAfter(apertura)) {
            throw new ValidacionException("horaCierre", "El cierre debe ser posterior a la apertura");
        }

        return transaccion.enTransaccion(() -> {
            repositorio.actualizarHorario(codigo, zona, apertura, cierre);
            auditoria.exitoso(actorId, "HORARIO_MERCADO_ACTUALIZADO", "MERCADO", codigo.name(),
                    Map.of("zonaHoraria", zona,
                            "horaApertura", apertura.toString(),
                            "horaCierre", cierre.toString()));
            return new ResultadoConfiguracionMercado(codigo.name(), "HORARIO_ACTUALIZADO", codigo.name());
        });
    }

    @Override
    public ResultadoConfiguracionMercado agregarFeriado(SolicitudFeriadoMercado solicitud,
                                                        UUID actorId) {
        Objects.requireNonNull(solicitud, "La solicitud es obligatoria");
        CodigoMercado codigo = parsearCodigo(solicitud.codigo());
        exigirMercado(codigo);
        LocalDate fecha = parsearFecha(solicitud.fecha());
        String descripcion = validarTexto(solicitud.descripcion(), "descripcion", MAX_DESCRIPCION);

        return transaccion.enTransaccion(() -> {
            repositorio.agregarFeriado(codigo, fecha, descripcion);
            auditoria.exitoso(actorId, "FERIADO_MERCADO_ALTA", "FERIADO_MERCADO", fecha.toString(),
                    Map.of("mercado", codigo.name(), "fecha", fecha.toString(), "descripcion", descripcion));
            return new ResultadoConfiguracionMercado(codigo.name(), "FERIADO_ALTA", fecha.toString());
        });
    }

    @Override
    public ResultadoConfiguracionMercado eliminarFeriado(String codigoValor, String fechaValor,
                                                         UUID actorId) {
        CodigoMercado codigo = parsearCodigo(codigoValor);
        exigirMercado(codigo);
        LocalDate fecha = parsearFecha(fechaValor);

        return transaccion.enTransaccion(() -> {
            if (!repositorio.eliminarFeriado(codigo, fecha)) {
                throw new ConfiguracionMercadoNoEncontradoException("el feriado", fecha.toString());
            }
            auditoria.exitoso(actorId, "FERIADO_MERCADO_BAJA", "FERIADO_MERCADO", fecha.toString(),
                    Map.of("mercado", codigo.name(), "fecha", fecha.toString()));
            return new ResultadoConfiguracionMercado(codigo.name(), "FERIADO_BAJA", fecha.toString());
        });
    }

    @Override
    public ResultadoConfiguracionMercado agregarRestriccion(SolicitudRestriccionMercado solicitud,
                                                            UUID actorId) {
        Objects.requireNonNull(solicitud, "La solicitud es obligatoria");
        CodigoMercado codigo = parsearCodigo(solicitud.codigo());
        exigirMercado(codigo);
        String motivo = validarTexto(solicitud.motivo(), "motivo", MAX_MOTIVO);
        Instant iniciaEn = parsearInstant(solicitud.iniciaEn(), "iniciaEn", false);
        Instant terminaEn = parsearInstant(solicitud.terminaEn(), "terminaEn", true);
        if (terminaEn != null && !terminaEn.isAfter(iniciaEn)) {
            throw new ValidacionException("terminaEn", "El fin debe ser posterior al inicio");
        }

        return transaccion.enTransaccion(() -> {
            UUID id = repositorio.agregarRestriccion(codigo, motivo, iniciaEn, terminaEn);
            auditoria.exitoso(actorId, "RESTRICCION_MERCADO_ALTA", "RESTRICCION_MERCADO", id.toString(),
                    Map.of("mercado", codigo.name(), "motivo", motivo,
                            "iniciaEn", iniciaEn.toString(),
                            "terminaEn", texto(terminaEn)));
            return new ResultadoConfiguracionMercado(codigo.name(), "RESTRICCION_ALTA", id.toString());
        });
    }

    @Override
    public ResultadoConfiguracionMercado desactivarRestriccion(String codigoValor, String idValor,
                                                               UUID actorId) {
        CodigoMercado codigo = parsearCodigo(codigoValor);
        exigirMercado(codigo);
        UUID id = parsearUuid(idValor);

        return transaccion.enTransaccion(() -> {
            if (!repositorio.desactivarRestriccion(codigo, id)) {
                throw new ConfiguracionMercadoNoEncontradoException("la restricción", id.toString());
            }
            auditoria.exitoso(actorId, "RESTRICCION_MERCADO_BAJA", "RESTRICCION_MERCADO", id.toString(),
                    Map.of("mercado", codigo.name(), "id", id.toString()));
            return new ResultadoConfiguracionMercado(codigo.name(), "RESTRICCION_BAJA", id.toString());
        });
    }

    private CodigoMercado parsearCodigo(String valor) {
        try {
            return CodigoMercado.desde(valor);
        } catch (IllegalArgumentException ex) {
            throw new MercadoNoEncontradoException(String.valueOf(valor));
        }
    }

    private void exigirMercado(CodigoMercado codigo) {
        if (catalogo.buscarPorCodigo(codigo).isEmpty()) {
            throw new MercadoNoEncontradoException(codigo.name());
        }
    }

    private String validarZona(String valor) {
        String zonaTexto = valor == null ? "" : valor.strip();
        if (zonaTexto.isEmpty() || zonaTexto.length() > MAX_ZONA) {
            throw new ValidacionException("zonaHoraria",
                    "La zona horaria debe ser un identificador IANA de hasta " + MAX_ZONA + " caracteres");
        }
        try {
            ZoneId zona = ZoneId.of(zonaTexto);
            if (!ZoneId.getAvailableZoneIds().contains(zona.getId())) {
                throw new ValidacionException("zonaHoraria", "La zona horaria debe ser un identificador IANA");
            }
            return zona.getId();
        } catch (DateTimeException ex) {
            throw new ValidacionException("zonaHoraria", "La zona horaria IANA no es válida");
        }
    }

    private LocalTime parsearHora(String valor, String campo) {
        String hora = valor == null ? "" : valor.strip();
        if (hora.isEmpty() || !hora.matches("\\d{2}:\\d{2}")) {
            throw new ValidacionException(campo, "La hora debe estar en formato HH:mm");
        }
        try {
            return LocalTime.parse(hora, FORMATO_HORA);
        } catch (DateTimeParseException ex) {
            throw new ValidacionException(campo, "La hora debe estar en formato HH:mm");
        }
    }

    private LocalDate parsearFecha(String valor) {
        String fecha = valor == null ? "" : valor.strip();
        if (fecha.isEmpty()) {
            throw new ValidacionException("fecha", "La fecha es obligatoria en formato yyyy-MM-dd");
        }
        try {
            return LocalDate.parse(fecha);
        } catch (DateTimeParseException ex) {
            throw new ValidacionException("fecha", "La fecha debe estar en formato ISO yyyy-MM-dd");
        }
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

    private Instant parsearInstant(String valor, String campo, boolean opcional) {
        String instante = valor == null ? "" : valor.strip();
        if (instante.isEmpty()) {
            if (opcional) {
                return null;
            }
            throw new ValidacionException(campo, "El instante es obligatorio en formato ISO-8601 UTC");
        }
        try {
            return Instant.parse(instante);
        } catch (DateTimeParseException ex) {
            throw new ValidacionException(campo, "El instante debe estar en formato ISO-8601 UTC");
        }
    }

    private UUID parsearUuid(String valor) {
        String id = valor == null ? "" : valor.strip();
        if (id.isEmpty()) {
            throw new ValidacionException("id", "El id de la restricción es obligatorio");
        }
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException ex) {
            throw new ValidacionException("id", "El id de la restricción debe ser un UUID");
        }
    }

    private String texto(Instant valor) {
        return valor == null ? "" : valor.toString();
    }
}
