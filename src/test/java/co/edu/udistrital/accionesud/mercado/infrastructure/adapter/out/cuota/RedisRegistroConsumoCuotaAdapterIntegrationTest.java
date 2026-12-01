package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota;

import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.cuota.LimitadorCuotaTokenBucketAdapter.Limite;
import co.edu.udistrital.accionesud.mercado.support.RelojControlable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integración real contra Redis 7 (Testcontainers): el consumo mensual de Marketstack queda en
 * Redis y un limitador nuevo (reinicio de la aplicación) parte de ese conteo, no de cero.
 * Se omite automáticamente si no hay Docker disponible.
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisRegistroConsumoCuotaAdapterIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static final String PREFIJO = RedisRegistroConsumoCuotaAdapter.PREFIJO_POR_DEFECTO;

    private static LettuceConnectionFactory conexion;
    private static StringRedisTemplate redis;

    private RelojControlable reloj;

    @BeforeAll
    static void conectar() {
        conexion = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        conexion.afterPropertiesSet();
        conexion.start();
        redis = new StringRedisTemplate(conexion);
    }

    @AfterAll
    static void desconectar() {
        conexion.destroy();
    }

    @BeforeEach
    void limpiar() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        reloj = new RelojControlable(Instant.parse("2026-12-01T09:00:00Z"));
    }

    private LimitadorCuotaTokenBucketAdapter limitadorMarketstack() {
        // Cada "reinicio" crea un adaptador nuevo: lo único compartido es Redis.
        return new LimitadorCuotaTokenBucketAdapter("MARKETSTACK",
                List.of(Limite.porMinuto(1), Limite.porMes(100)), 60, reloj,
                new RedisRegistroConsumoCuotaAdapter(redis, PREFIJO));
    }

    @Test
    void elConteoMensualSobreviveAlReinicio() {
        LimitadorCuotaTokenBucketAdapter antes = limitadorMarketstack();
        for (int i = 0; i < 60; i++) {
            assertThat(antes.intentarConsumir()).isTrue();
            reloj.avanzar(Duration.ofMinutes(1));
        }

        assertThat(limitadorMarketstack().intentarConsumir()).isFalse();
    }

    @Test
    void guardaUnaEntradaPorLlamadaConExpiracion() {
        LimitadorCuotaTokenBucketAdapter limitador = limitadorMarketstack();
        limitador.intentarConsumir();
        reloj.avanzar(Duration.ofMinutes(1));
        limitador.intentarConsumir();

        String clave = PREFIJO + "MARKETSTACK:" + Duration.ofDays(31);
        assertThat(redis.opsForZSet().zCard(clave)).isEqualTo(2);
        assertThat(redis.getExpire(clave)).isPositive();
    }

    @Test
    void lasLlamadasFueraDeLaVentanaNoCuentan() {
        LimitadorCuotaTokenBucketAdapter antes = limitadorMarketstack();
        for (int i = 0; i < 60; i++) {
            antes.intentarConsumir();
            reloj.avanzar(Duration.ofMinutes(1));
        }

        reloj.avanzar(Duration.ofDays(31));

        assertThat(limitadorMarketstack().intentarConsumir()).isTrue();
    }
}
