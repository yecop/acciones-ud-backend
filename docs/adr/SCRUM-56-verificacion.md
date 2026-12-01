# SCRUM-56 — verificación independiente

Fecha: 2026-12-01  
Verificación inicial anterior al pull de main y a los cambios solicitados en revisión. La verificación
vigente se registra en la última sección de este documento.

## Checklist por criterio

| Criterio | Estado | Evidencia y límite |
|---|---|---|
| C1 — Correlación HTTP | **PASS** | `TraceIdStructuredLogIntegrationTest` comprueba header válido/generado, mismo UUID en respuesta y evento JSON, excepción y limpieza/restauración de MDC. Incluido en la ejecución completa exitosa. |
| C2 — Trazas de trabajos y eventos síncronos | **PASS** | `CriticalSchedulerTraceIntegrationTest` cubre seis métodos programados, caminos de éxito/fallo, UUID, evento `process.execution.failed` y restauración MDC; incluido en la ejecución completa. |
| C3 — Evento local de fallo de proveedor | **PASS con alcance delimitado** | Pruebas locales demuestran emisión/redacción para los escenarios concretos de la matriz; no se infiere cobertura de modos no probados. Ingestión y entrega externa se difieren fuera de SCRUM-56 por decisión explícita del usuario. |
| C4 — Agotamiento de cuota | **PASS en prueba dirigida; CI final pendiente** | `CuotaExhaustionEventIntegrationTest` verifica los cuatro proveedores, eventos estructurados y logs ERROR limitados durante rechazos múltiples dentro de 10 s, y una nueva emisión al cumplirlo; todas las llamadas se mantienen rechazadas. La entrega externa se difiere fuera de SCRUM-56. La ejecución dirigida final pasó; falta el CI completo del último commit. |
| C5 — Redacción de secretos | **PASS** | `SecretRedactionIntegrationTest` ejercita canarios y comprueba los eventos del appender y la respuesta HTTP, incluyendo ausencia de throwable en eventos de proveedor. Incluido en `clean verify`. El alcance de PASS corresponde a los canales y fixtures enumerados en la matriz. |
| C6 — JSON por ambiente | **PASS** | `ObservabilityProfileConfigurationTest` serializa y parsea logs JSON para `dev`, `staging`, `prod` y `test`, y verifica configuración de consola/environment. Destino, notificaciones y retención se difieren fuera de SCRUM-56 por decisión explícita del usuario. |

## Pruebas y ejecución

La ejecución inicial incluyó suites de observabilidad, WireMock, SMTP falso y encoder Logstash. La
matriz `SCRUM-56-tests.md` identifica las pruebas locales y el artefacto operacional diferido.

## Riesgos residuales y acciones de cierre

- Ingestión, regla/entrega de alertas, destinos y retención/purga requieren configuración real del
  collector por ambiente y `CollectorAcceptance`; se difieren a la tarea operacional posterior.
- La matriz limita explícitamente lo demostrado por pruebas de proveedores: no inferir cobertura de
  timeout, interrupción, conexión o respuesta malformada a partir de pruebas 503 de un adaptador.
- Las pruebas PostgreSQL/Testcontainers quedan omitidas localmente por Docker ausente; revisar CI con Docker
  cuando se necesite aceptación de esas suites.

## Revisión posterior a los cambios solicitados

- **Cuota:** PASS en la prueba dirigida final. El evento estructurado comparte el rate limit de 10 segundos con la alarma legacy. La prueba aplica varios rechazos por intervalo y verifica eventos/logs y su siguiente emisión al alcanzar el límite.
- **Alcance externo C3/C4/C6:** DIFERIDO EXPLÍCITAMENTE fuera de SCRUM-56, según la decisión de usuario “Solo JSON stdout, collector y retención externos”. Los documentos actualizados no afirman ingestión, notificación del collector, destino ni purga aceptados.
- **Ejecución real posterior a pull de main:** `AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B clean verify` terminó **BUILD SUCCESS; 774 tests, 0 failures, 0 errors, 155 skipped**. Los omitidos son PostgreSQL/Testcontainers por ausencia de Docker local.
- **Límite de verificación:** falta el CI de GitHub correspondiente al commit con estos cambios; no se debe marcar la rama actual como verificada remotamente hasta que ese check termine verde.

## Verificación independiente — revisión de diagnóstico interno

| Criterio | Estado | Evidencia de esta revisión |
|---|---|---|
| C1 | **PASS** | Sin cambios en esta ronda; suite completa vuelve a pasar. |
| C2 | **PASS** | `CriticalSchedulerTraceIntegrationTest` valida diagnóstico interno limitado y ausencia de mensaje/Throwable para seis jobs. |
| C3 | **PASS con alcance delimitado** | Suite completa pasa; recepción/regla externa sigue expresamente diferida y pendiente de documentación en Jira. |
| C4 | **PASS** | Suite completa pasa e incluye el limitador de cuota corregido. |
| C5 | **PASS** | Tests dirigidos (11/11) y `clean verify` (776 tests, 0 fallos); handler interno conserva tipo/frames y proveedor solo tipo sin mensaje/causa/Throwable. |
| C6 | **PASS local** | Suite completa pasa; destino/retención externos siguen diferidos y pendientes de documentación en Jira. |

**Riesgos residuales:** 155 pruebas PostgreSQL/Testcontainers omitidas por falta de Docker local; checks CI del nuevo commit todavía pendientes; evidencia del collector y actualización de SCRUM-56/SCRUM-57 requieren entorno/integración Jira disponibles. No se cierra la revisión hasta obtener aprobación del PR.
