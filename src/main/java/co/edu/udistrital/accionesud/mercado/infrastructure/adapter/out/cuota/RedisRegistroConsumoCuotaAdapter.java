package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota;

import co.edu.udistrital.accionesud.mercado.domain.port.out.RegistroConsumoCuotaPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Registro de consumo de cuota en Redis: un SORTED SET por proveedor y ventana, con una
 * entrada por llamada cuyo score es el instante (epoch ms).
 *
 * <pre>
 * accionesud:cuota:MARKETSTACK:PT744H → { &lt;uuid&gt; : 1764583200000, ... }
 * </pre>
 *
 * <p>Las entradas fuera de la ventana se purgan al leer y la clave expira tras un periodo
 * sin llamadas. Si Redis no está disponible se registra una advertencia y el limitador sigue
 * operando con su conteo en memoria (no se bloquea la aplicación por la caída de Redis).</p>
 */
public class RedisRegistroConsumoCuotaAdapter implements RegistroConsumoCuotaPort {

    public static final String PREFIJO_POR_DEFECTO = "accionesud:cuota:";

    private static final Logger log = LoggerFactory.getLogger(RedisRegistroConsumoCuotaAdapter.class);

    private final StringRedisTemplate redis;
    private final String prefijo;

    public RedisRegistroConsumoCuotaAdapter(StringRedisTemplate redis, String prefijo) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.prefijo = Objects.requireNonNull(prefijo, "prefijo");
    }

    @Override
    public List<Instant> llamadasDesde(String proveedor, Duration periodo, Instant desde) {
        String clave = clave(proveedor, periodo);
        try {
            ZSetOperations<String, String> zset = redis.opsForZSet();
            zset.removeRangeByScore(clave, Double.NEGATIVE_INFINITY, desde.toEpochMilli());
            Set<ZSetOperations.TypedTuple<String>> entradas =
                    zset.rangeByScoreWithScores(clave, desde.toEpochMilli() + 1, Double.POSITIVE_INFINITY);
            if (entradas == null) {
                return List.of();
            }
            return entradas.stream()
                    .map(ZSetOperations.TypedTuple::getScore)
                    .filter(Objects::nonNull)
                    .map(score -> Instant.ofEpochMilli(score.longValue()))
                    .sorted(Comparator.naturalOrder())
                    .toList();
        } catch (DataAccessException e) {
            log.warn("No se pudo leer el consumo de cuota de {} en Redis ({}); se parte de cero.",
                    proveedor, e.getMessage());
            return List.of();
        }
    }

    @Override
    public void registrar(String proveedor, Duration periodo, Instant instante) {
        String clave = clave(proveedor, periodo);
        try {
            redis.opsForZSet().add(clave, UUID.randomUUID().toString(), instante.toEpochMilli());
            redis.expire(clave, periodo);
        } catch (DataAccessException e) {
            log.warn("No se pudo registrar el consumo de cuota de {} en Redis ({}).", proveedor, e.getMessage());
        }
    }

    private String clave(String proveedor, Duration periodo) {
        return prefijo + proveedor.toUpperCase(Locale.ROOT) + ":" + periodo;
    }
}
