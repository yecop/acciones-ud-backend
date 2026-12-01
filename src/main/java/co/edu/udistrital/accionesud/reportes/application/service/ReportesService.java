package co.edu.udistrital.accionesud.reportes.application.service;

import co.edu.udistrital.accionesud.reportes.application.port.in.ConsultarReportesUseCase;
import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesRepositoryPort;
import co.edu.udistrital.accionesud.reportes.application.port.out.ReportesSnapshotPort;
import co.edu.udistrital.accionesud.reportes.domain.exception.ReporteNoEncontradoException;
import co.edu.udistrital.accionesud.shared.application.port.out.AccesoComisionistaPort;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Reportes JSON aislados por cuenta; autorización y consultas comparten snapshot. */
public class ReportesService implements ConsultarReportesUseCase {
    public static final int TAMANO_DEFECTO = 50;
    public static final int TAMANO_MAXIMO = 200;

    private final ReportesRepositoryPort repositorio;
    private final ReportesSnapshotPort snapshot;
    private final AccesoComisionistaPort acceso;

    public ReportesService(ReportesRepositoryPort repositorio, ReportesSnapshotPort snapshot,
                           AccesoComisionistaPort acceso) {
        this.repositorio = Objects.requireNonNull(repositorio);
        this.snapshot = Objects.requireNonNull(snapshot);
        this.acceso = Objects.requireNonNull(acceso);
    }

    @Override
    public Map<String, Object> deInversionista(UUID inversionistaId, Instant desde, Instant hasta,
                                               int pagina, int tamano) {
        validar(desde, hasta, pagina, tamano);
        return snapshot.repetir(() -> {
            UUID cuentaId = repositorio.cuentaDelInversionista(inversionistaId)
                    .orElseThrow(ReporteNoEncontradoException::new);
            return respuesta(cuentaId, null, desde, hasta, pagina, tamano);
        });
    }

    @Override
    public Map<String, Object> deComisionista(UUID comisionistaId, UUID clienteId, Instant desde, Instant hasta,
                                              int pagina, int tamano) {
        validar(desde, hasta, pagina, tamano);
        if (clienteId == null) {
            throw new ValidacionException("clienteId", "es obligatorio");
        }
        return snapshot.repetir(() -> {
            if (!acceso.puedeAcceder(comisionistaId, clienteId)) {
                throw new ReporteNoEncontradoException();
            }
            UUID cuentaId = repositorio.cuentaDelCliente(clienteId)
                    .orElseThrow(ReporteNoEncontradoException::new);
            return respuesta(cuentaId, comisionistaId, desde, hasta, pagina, tamano);
        });
    }

    private Map<String, Object> respuesta(UUID cuentaId, UUID comisionistaId, Instant desde, Instant hasta,
                                          int pagina, int tamano) {
        Map<String, Object> resultado = new LinkedHashMap<>(repositorio.generar(cuentaId, comisionistaId,
                desde, hasta, pagina, tamano));
        resultado.put("desde", desde);
        resultado.put("hasta", hasta);
        resultado.put("cuentaId", cuentaId);
        resultado.put("pagina", pagina);
        resultado.put("tamano", tamano);
        return resultado;
    }

    private static void validar(Instant desde, Instant hasta, int pagina, int tamano) {
        if (desde == null) throw new ValidacionException("desde", "es obligatorio");
        if (hasta == null) throw new ValidacionException("hasta", "es obligatorio");
        if (desde.isAfter(hasta)) throw new ValidacionException("desde", "debe ser menor o igual que hasta");
        if (pagina < 0) throw new ValidacionException("pagina", "debe ser mayor o igual que cero");
        if (tamano < 1 || tamano > TAMANO_MAXIMO) {
            throw new ValidacionException("tamano", "debe estar entre 1 y " + TAMANO_MAXIMO);
        }
    }
}
