package co.edu.udistrital.accionesud.ordenes.application.service;

import co.edu.udistrital.accionesud.ordenes.application.dto.ResultadoLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.dto.SolicitudLiquidacionComision;
import co.edu.udistrital.accionesud.ordenes.application.port.in.LiquidarComisionUseCase;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ComisionLiquidacionRepositoryPort.DatosOrdenComision;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ParametrosPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionCalculada;
import co.edu.udistrital.accionesud.ordenes.domain.model.ComisionLiquidada;
import co.edu.udistrital.accionesud.ordenes.domain.service.CalculadoraComision;
import co.edu.udistrital.accionesud.shared.application.port.out.TrazabilidadPort;
import co.edu.udistrital.accionesud.shared.application.port.out.TransaccionPort;
import co.edu.udistrital.accionesud.shared.application.service.RegistradorAuditoria;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Liquida la comisión de una transacción confirmada y la persiste con su desglose (SCRUM-45).
 *
 * <p>Toda la escritura ocurre dentro de {@link TransaccionPort}. La preconsulta evita recalcular
 * un reintento y el {@code INSERT ... ON CONFLICT DO NOTHING} garantiza una sola fila aunque dos
 * peticiones concurrentes pasen la preconsulta.</p>
 *
 * <p>El inversionista y el comisionista se leen de la orden (snapshot tomado al crearla), nunca de
 * la solicitud ni de la asignación vigente: un cambio posterior de comisionista no puede alterar
 * el reparto de una orden ya enviada.</p>
 */
public class LiquidarComisionService implements LiquidarComisionUseCase {

    static final String CLAVE_PORCENTAJE = "comision.porcentaje";
    static final String CLAVE_REPARTO_PLATAFORMA = "comision.reparto.plataforma";
    static final BigDecimal PORCENTAJE_POR_DEFECTO = new BigDecimal("2.00");
    static final BigDecimal REPARTO_PLATAFORMA_POR_DEFECTO = new BigDecimal("60.00");

    private final ComisionLiquidacionRepositoryPort repositorio;
    private final ParametrosPort parametros;
    private final CalculadoraComision calculadora;
    private final TransaccionPort transaccion;
    private final Clock reloj;
    private final RegistradorAuditoria auditoria;
    private final TrazabilidadPort trazabilidad;

    public LiquidarComisionService(ComisionLiquidacionRepositoryPort repositorio,
                                   ParametrosPort parametros,
                                   CalculadoraComision calculadora,
                                   TransaccionPort transaccion,
                                   Clock reloj,
                                   RegistradorAuditoria auditoria,
                                   TrazabilidadPort trazabilidad) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.parametros = Objects.requireNonNull(parametros);
        this.calculadora = Objects.requireNonNull(calculadora);
        this.transaccion = Objects.requireNonNull(transaccion);
        this.reloj = Objects.requireNonNull(reloj);
        this.auditoria = Objects.requireNonNull(auditoria);
        this.trazabilidad = Objects.requireNonNull(trazabilidad);
    }

    @Override
    public ResultadoLiquidacionComision liquidar(SolicitudLiquidacionComision solicitud) {
        Objects.requireNonNull(solicitud, "La solicitud es obligatoria");
        validar(solicitud);

        return transaccion.enTransaccion(() -> {
            if (!repositorio.existeTransaccionReal(solicitud.transaccionId(), solicitud.ordenId())) {
                throw new ValidacionException("transaccion",
                        "la transacción real de la orden no existe; no se puede liquidar su comisión");
            }
            Optional<ComisionLiquidada> previa = repositorio.buscarPorTransaccion(solicitud.transaccionId());
            if (previa.isPresent()) {
                return desde(previa.get(), solicitud.ordenId(), false);
            }

            DatosOrdenComision datosOrden = repositorio.buscarDatosOrden(solicitud.ordenId())
                    .orElseThrow(() -> new ValidacionException("orden",
                            "la orden no existe; no se puede liquidar su comisión"));
            UUID comisionistaId = datosOrden.comisionistaId();
            BigDecimal porcentaje = parametro(CLAVE_PORCENTAJE, PORCENTAJE_POR_DEFECTO);
            BigDecimal repartoPlataforma = parametro(CLAVE_REPARTO_PLATAFORMA,
                    REPARTO_PLATAFORMA_POR_DEFECTO);
            ComisionCalculada calculada = calcular(solicitud, porcentaje, repartoPlataforma, comisionistaId);

            ComisionLiquidada comision = new ComisionLiquidada(solicitud.transaccionId(), solicitud.ordenId(),
                    porcentaje, calculada.valor(), calculada.valorPlataforma(), calculada.valorComisionista(),
                    comisionistaId, reloj.instant(), trazabilidad.traceIdActual());
            boolean insertada = repositorio.guardar(comision);
            if (insertada) {
                registrarAuditoria(solicitud, comision, datosOrden.inversionistaId());
            }
            ComisionLiquidada persistida = repositorio.buscarPorTransaccion(solicitud.transaccionId())
                    .orElse(comision);
            return desde(persistida, solicitud.ordenId(), insertada);
        });
    }

    private static void validar(SolicitudLiquidacionComision solicitud) {
        if (solicitud.simulada()) {
            throw new ValidacionException("transaccion",
                    "una ejecución simulada no genera comisión");
        }
        if (solicitud.cantidad() < 1) {
            throw new ValidacionException("cantidad", "debe ser al menos 1");
        }
        if (solicitud.precio() == null || solicitud.precio().signum() <= 0) {
            throw new ValidacionException("precio", "debe ser mayor que cero");
        }
        if (solicitud.ejecutadaEn() == null) {
            throw new ValidacionException("ejecutadaEn", "es obligatoria");
        }
        if (solicitud.lado() == null) {
            throw new ValidacionException("lado", "es obligatorio");
        }
    }

    private BigDecimal parametro(String clave, BigDecimal defecto) {
        return parametros.obtenerDecimal(clave).orElse(defecto);
    }

    private ComisionCalculada calcular(SolicitudLiquidacionComision solicitud, BigDecimal porcentaje,
                                       BigDecimal repartoPlataforma, UUID comisionistaId) {
        try {
            return calculadora.calcular(solicitud.precio(), solicitud.cantidad(), porcentaje,
                    repartoPlataforma, comisionistaId != null, solicitud.lado());
        } catch (IllegalArgumentException ex) {
            throw new ValidacionException("parametros", ex.getMessage());
        }
    }

    private void registrarAuditoria(SolicitudLiquidacionComision solicitud, ComisionLiquidada comision,
                                    UUID inversionistaId) {
        auditoria.exitoso(solicitud.actorId(), "LIQUIDACION_COMISION", "COMISION",
                comision.transaccionId().toString(), Map.of(
                        "transaccionId", comision.transaccionId().toString(),
                        "ordenId", texto(comision.ordenId()),
                        "inversionistaId", texto(inversionistaId),
                        "porcentaje", comision.porcentaje().toPlainString(),
                        "montoTotal", comision.montoTotal().toPlainString(),
                        "montoPlataforma", comision.montoPlataforma().toPlainString(),
                        "montoComisionista", comision.montoComisionista().toPlainString(),
                        "comisionistaId", texto(comision.comisionistaId()),
                        "liquidadaEn", texto(comision.liquidadaEn()),
                        "traceId", comision.traceId() == null ? "" : comision.traceId()));
    }

    private static String texto(Object valor) {
        return valor == null ? "" : valor.toString();
    }

    private static ResultadoLiquidacionComision desde(ComisionLiquidada comision, UUID ordenId,
                                                      boolean nueva) {
        return new ResultadoLiquidacionComision(comision.transaccionId(), ordenId, comision.porcentaje(),
                comision.montoTotal(), comision.montoPlataforma(), comision.montoComisionista(),
                comision.comisionistaId(), comision.liquidadaEn(), comision.traceId(), nueva);
    }
}
