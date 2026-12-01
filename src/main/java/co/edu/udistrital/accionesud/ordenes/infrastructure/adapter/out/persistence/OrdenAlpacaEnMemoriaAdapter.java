package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.OrdenAlpacaRepositoryPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EstadoExterno;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Repositorio en memoria con el mismo contrato que el JDBC (SCRUM-43). Respeta las dos reglas que
 * importan a los tests: guarda de monotonía de estados e {@code INSERT ... ON CONFLICT DO NOTHING}
 * de fills por {@code id_ejecucion_externa}. Expone consultas de solo lectura para aseverar.
 */
public class OrdenAlpacaEnMemoriaAdapter implements OrdenAlpacaRepositoryPort {

    private final Clock reloj;
    private final Map<String, OrdenLocal> ordenes = new ConcurrentHashMap<>();
    private final Map<String, Integer> intentos = new ConcurrentHashMap<>();
    private final Map<String, Instant> primerosIntentos = new ConcurrentHashMap<>();
    private final Map<String, String> idsExternos = new ConcurrentHashMap<>();
    private final Map<String, EstadoExterno> estadosExternos = new ConcurrentHashMap<>();
    private final Map<String, Integer> estadosInternos = new ConcurrentHashMap<>();
    private final Map<String, String> motivos = new ConcurrentHashMap<>();
    private final Map<String, String> traceIds = new ConcurrentHashMap<>();
    private final Map<String, Instant> sincronizadosEn = new ConcurrentHashMap<>();
    private final Map<String, Instant> enviadasAMercadoEn = new ConcurrentHashMap<>();
    private final Map<String, List<FillReal>> fills = new ConcurrentHashMap<>();
    private final Map<String, List<String>> historial = new ConcurrentHashMap<>();
    private final Set<String> transacciones = ConcurrentHashMap.newKeySet();

    public OrdenAlpacaEnMemoriaAdapter() {
        this(Clock.systemUTC());
    }

    public OrdenAlpacaEnMemoriaAdapter(Clock reloj) {
        this.reloj = Objects.requireNonNull(reloj);
    }

    @Override
    public void insertar(OrdenLocal orden) {
        String id = orden.clientOrderId();
        if (ordenes.putIfAbsent(id, orden) != null) {
            throw new IllegalStateException("client_order_id duplicado: " + id);
        }
        estadosInternos.put(id, 1);
        traceIds.put(id, orden.traceId());
        historial.put(id, new ArrayList<>(List.of("PENDIENTE")));
        fills.put(id, new ArrayList<>());
    }

    @Override
    public Optional<OrdenLocal> buscarPorClientOrderId(String clientOrderId) {
        return Optional.ofNullable(ordenes.get(clientOrderId));
    }

    @Override
    public Optional<String> buscarIdExterno(String clientOrderId) {
        return Optional.ofNullable(idsExternos.get(clientOrderId));
    }

    @Override
    public Optional<Instant> primerIntentoEn(String clientOrderId) {
        return Optional.ofNullable(primerosIntentos.get(clientOrderId));
    }

    @Override
    public List<OrdenLocal> pendientesDeSincronizacion() {
        List<OrdenLocal> pendientes = new ArrayList<>();
        for (Map.Entry<String, OrdenLocal> entrada : ordenes.entrySet()) {
            Integer estado = estadosInternos.get(entrada.getKey());
            EstadoExterno externo = estadosExternos.get(entrada.getKey());
            if (estado != null && !Set.of(5, 6, 7, 9, 10, 11).contains(estado)
                    && (!idsExternos.containsKey(entrada.getKey()) || externo == null
                    || Set.of(EstadoExterno.UNKNOWN, EstadoExterno.NEW, EstadoExterno.ACCEPTED,
                            EstadoExterno.PARTIALLY_FILLED, EstadoExterno.PENDING_CANCEL).contains(externo))) {
                pendientes.add(entrada.getValue());
            }
        }
        return List.copyOf(pendientes);
    }

    @Override
    public int registrarIntento(String clientOrderId, Instant ahora) {
        Integer estado = estadosInternos.get(clientOrderId);
        if (!ordenes.containsKey(clientOrderId) || estado == null || (estado != 1 && estado != 8)) {
            return 0;
        }
        primerosIntentos.putIfAbsent(clientOrderId, ahora);
        return intentos.merge(clientOrderId, 1, Integer::sum);
    }

    @Override
    public ResultadoGuardado guardar(DatosSincronizacion datos) {
        String id = datos.clientOrderId();
        if (!ordenes.containsKey(id)) {
            throw new IllegalStateException("La orden " + id + " no existe localmente");
        }
        EstadoExterno previo = estadosExternos.get(id);
        if (Integer.valueOf(5).equals(estadosInternos.get(id))) {
            return new ResultadoGuardado(false, false, false, previo, null, null, null);
        }
        if (datos.idExterno() != null) {
            for (Map.Entry<String, String> entrada : idsExternos.entrySet()) {
                if (datos.idExterno().equals(entrada.getValue()) && !id.equals(entrada.getKey())) {
                    return new ResultadoGuardado(false, false, true, null, null, null, null);
                }
            }
        }
        boolean actualiza = previo == null
                || (!previo.terminal() && datos.estadoExterno().fuerza() > previo.fuerza());
        Instant ahora = datos.ahora() == null ? reloj.instant() : datos.ahora();
        sincronizadosEn.put(id, ahora);
        if (!actualiza) {
            return new ResultadoGuardado(false, false, false, previo, null, null, null);
        }
        if (datos.idExterno() != null) {
            idsExternos.put(id, datos.idExterno());
        }
        estadosExternos.put(id, datos.estadoExterno());
        estadosInternos.put(id, datos.estadoExterno().estadoInterno());
        traceIds.put(id, datos.traceId());
        if (datos.motivoRechazo() != null) {
            motivos.put(id, datos.motivoRechazo());
        }
        if (datos.estadoExterno().implicaEnvioAMercado()) {
            enviadasAMercadoEn.putIfAbsent(id, ahora);
        }
        historial.computeIfAbsent(id, k -> new ArrayList<>()).add(datos.estadoExterno().valor());

        boolean fillNuevo = false;
        List<FillReal> guardados = fills.computeIfAbsent(id, k -> new ArrayList<>());
        Set<String> conocidos = new LinkedHashSet<>();
        for (FillReal existente : guardados) {
            conocidos.add(existente.idExterno());
        }
        for (FillReal fill : datos.fills()) {
            if (conocidos.add(fill.idExterno())) {
                guardados.add(fill);
                fillNuevo = true;
            }
        }
        BigDecimal cantidad = null;
        BigDecimal precio = null;
        String referencia = null;
        if (!guardados.isEmpty()) {
            BigDecimal totalUnidades = BigDecimal.ZERO;
            BigDecimal importe = BigDecimal.ZERO;
            for (FillReal fill : guardados) {
                totalUnidades = totalUnidades.add(BigDecimal.valueOf(fill.cantidad()));
                importe = importe.add(fill.precio().multiply(BigDecimal.valueOf(fill.cantidad())));
            }
            if (totalUnidades.signum() > 0) {
                cantidad = totalUnidades;
                precio = importe.divide(totalUnidades, 4, RoundingMode.HALF_UP);
                referencia = guardados.get(guardados.size() - 1).idExterno();
                transacciones.add(id);
            }
        }
        return new ResultadoGuardado(true, fillNuevo, false, previo, cantidad, precio, referencia);
    }

    @Override
    public void marcarRevision(String clientOrderId, String motivo, String traceId) {
        marcar(clientOrderId, 8, EstadoExterno.UNKNOWN, motivo, traceId);
    }

    @Override
    public void marcarFallo(String clientOrderId, String motivo, String traceId) {
        marcar(clientOrderId, 9, EstadoExterno.UNKNOWN, motivo, traceId);
    }

    @Override
    public void marcarRechazo(String clientOrderId, String motivo, String traceId) {
        marcar(clientOrderId, 6, EstadoExterno.REJECTED, motivo, traceId);
    }

    private void marcar(String clientOrderId, int estado, EstadoExterno externo, String motivo,
                        String traceId) {
        if (Integer.valueOf(5).equals(estadosInternos.get(clientOrderId))) {
            return;
        }
        estadosInternos.put(clientOrderId, estado);
        estadosExternos.put(clientOrderId, externo);
        motivos.put(clientOrderId, motivo);
        traceIds.put(clientOrderId, traceId);
        sincronizadosEn.put(clientOrderId, reloj.instant());
        historial.computeIfAbsent(clientOrderId, k -> new ArrayList<>()).add(externo.valor());
    }

    // ------------------------------------------------------------ solo lectura (tests)

    public Integer estadoInterno(String clientOrderId) {
        return estadosInternos.get(clientOrderId);
    }

    public EstadoExterno estadoExterno(String clientOrderId) {
        return estadosExternos.get(clientOrderId);
    }

    public String motivo(String clientOrderId) {
        return motivos.get(clientOrderId);
    }

    public String traceId(String clientOrderId) {
        return traceIds.get(clientOrderId);
    }

    public Instant sincronizadoEn(String clientOrderId) {
        return sincronizadosEn.get(clientOrderId);
    }

    public Instant enviadaAMercadoEn(String clientOrderId) {
        return enviadasAMercadoEn.get(clientOrderId);
    }

    public List<FillReal> fills(String clientOrderId) {
        return List.copyOf(fills.getOrDefault(clientOrderId, List.of()));
    }

    public List<String> historial(String clientOrderId) {
        return List.copyOf(historial.getOrDefault(clientOrderId, List.of()));
    }

    @Override
    public int intentosEnvio(String clientOrderId) {
        return intentos.getOrDefault(clientOrderId, 0);
    }

    public int intentos(String clientOrderId) {
        return intentosEnvio(clientOrderId);
    }

    public int numeroTransacciones(String clientOrderId) {
        return transacciones.contains(clientOrderId) ? 1 : 0;
    }

    public int numeroOrdenes() {
        return ordenes.size();
    }
}
