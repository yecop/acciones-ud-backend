package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota;

import co.edu.udistrital.accionesud.mercado.domain.port.out.RegistroConsumoCuotaPort;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registro de consumo de cuota en memoria. Solo conserva el conteo mientras viva esta
 * instancia (no entre reinicios del proceso): se usa con la caché en modo {@code memoria}
 * (desarrollo y pruebas). En producción se usa {@link RedisRegistroConsumoCuotaAdapter}.
 */
public class InMemoryRegistroConsumoCuotaAdapter implements RegistroConsumoCuotaPort {

    private final Map<String, List<Instant>> llamadas = new ConcurrentHashMap<>();

    @Override
    public List<Instant> llamadasDesde(String proveedor, Duration periodo, Instant desde) {
        List<Instant> registradas = llamadas.getOrDefault(clave(proveedor, periodo), List.of());
        synchronized (registradas) {
            return registradas.stream().filter(i -> i.isAfter(desde)).sorted().toList();
        }
    }

    @Override
    public void registrar(String proveedor, Duration periodo, Instant instante) {
        List<Instant> registradas = llamadas.computeIfAbsent(clave(proveedor, periodo), k -> new ArrayList<>());
        synchronized (registradas) {
            registradas.removeIf(i -> !i.isAfter(instante.minus(periodo)));
            registradas.add(instante);
        }
    }

    private static String clave(String proveedor, Duration periodo) {
        return proveedor + ":" + periodo;
    }
}
