# SCRUM-49 — reporte de ejecución

Fecha de ejecución: 2026-11-30

## Resultado local

Comandos ejecutados desde la rama `feature/SCRUM-49-reportes-por-perfil`:

- `./mvnw -B -DskipTests test`: **BUILD SUCCESS**, compilación principal y de pruebas.
- `./mvnw -B -Dtest=ReportesPostgresIntegrationTest test`: **BUILD SUCCESS**, 19 tests, 0 fallos, 0 errores, 19 omitidos porque Testcontainers no encontró Docker (`/var/run/docker.sock` no está disponible). Esta ejecución fue antes del último test agregado.
- `./mvnw -B clean verify` (con permisos locales para permitir sockets y attach dinámico de JVM): **BUILD SUCCESS**, 697 tests, 0 fallos, 0 errores, 141 omitidos.

Los 19 tests PostgreSQL de SCRUM-49 están entre los 141 omitidos. El resultado global confirma las suites que pudieron ejecutarse, pero no verifica los criterios que dependen de PostgreSQL.

## Verificación requerida en CI

Ejecutar `ReportesPostgresIntegrationTest` en CI con Docker disponible confirmando sus 19 tests con `Skipped: 0`. El checklist debe marcar como pendiente cualquier criterio cuyo test de integración haya sido omitido localmente.
