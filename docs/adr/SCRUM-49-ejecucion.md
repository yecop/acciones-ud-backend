# SCRUM-49 — reporte de ejecución

Fecha de ejecución: 2026-11-30

## Resultado local

Comandos ejecutados desde la rama `feature/SCRUM-49-reportes-por-perfil`:

- `./mvnw -B -DskipTests test`: **BUILD SUCCESS**, compilación principal y de pruebas.
- `./mvnw -B -Dtest=ReportesPostgresIntegrationTest test`: **BUILD SUCCESS**, 19 tests, 0 fallos, 0 errores, 19 omitidos porque Testcontainers no encontró Docker (`/var/run/docker.sock` no está disponible). Esta ejecución fue antes del último test agregado.
- `./mvnw -B clean verify` (con permisos locales para permitir sockets y attach dinámico de JVM): **BUILD SUCCESS**, 697 tests, 0 fallos, 0 errores, 141 omitidos.

Los 19 tests PostgreSQL de SCRUM-49 están entre los 141 omitidos. El resultado global confirma las suites que pudieron ejecutarse, pero no verifica los criterios que dependen de PostgreSQL.

## Verificación requerida en CI

La primera ejecución de CI para el PR #30 sí levantó Docker y ejecutó los 19 tests PostgreSQL, y detectó que `JdbcTemplate` no puede inferir el tipo SQL de `Instant` pasado a `queryForObject`: 14 aserciones recibieron HTTP 500 y 1 test concurrente falló con `BadSqlGrammarException`. Se corrigieron los parámetros de rango para pasar `Timestamp` explícitos a las consultas de agregación.

La segunda ejecución (`46570320641`) ejecutó los 19 tests y dejó 3 fallos, sin errores ni omisiones: la aserción concurrente comparaba `Integer` con `Long`; el test diario asumía que la fecha de venta era el primer día del resumen; y el caso de precisión parcial tenía valores de fixture incorrectos para un precio por acción. Se corrigieron los tres tests/fixtures.

La tercera ejecución, sobre el commit `5e264de` (`46570830182`), terminó **BUILD SUCCESS**: 697 tests, 0 fallos, 0 errores y 0 omitidos. `ReportesPostgresIntegrationTest`: 19 tests, 0 fallos, 0 errores, 0 omitidos. El guard de CI para suites PostgreSQL también pasó. Esta es la evidencia final para los criterios de integración.
