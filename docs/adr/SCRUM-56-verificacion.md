# SCRUM-56 — verificación independiente

Fecha: 2026-12-01  
Commit revisado: `fb9b3a588e7f3788547655488bcc3f4335582ef1` (worktree de la rama
`feature/SCRUM-56-logs-centralizados-alertas`).  
Ejecución reportada: `AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B clean verify`;
**BUILD SUCCESS, 693 tests, 0 failures, 0 errors, 122 skipped**. Las pruebas omitidas son de
PostgreSQL/Testcontainers porque Docker no estaba disponible.

## Checklist por criterio

| Criterio | Estado | Evidencia y límite |
|---|---|---|
| C1 — Correlación HTTP | **PASS** | `TraceIdStructuredLogIntegrationTest` comprueba header válido/generado, mismo UUID en respuesta y evento JSON, excepción y limpieza/restauración de MDC. Incluido en la ejecución completa exitosa. |
| C2 — Trazas de trabajos y eventos síncronos | **PASS** | `CriticalSchedulerTraceIntegrationTest` cubre seis métodos programados, caminos de éxito/fallo, UUID, evento `process.execution.failed` y restauración MDC; incluido en la ejecución completa. |
| C3 — Fallos de proveedores y alarma externa | **BLOCKED** | Las pruebas locales de eventos por adaptador/WireMock/SMTP falso se ejecutaron en la suite completa; demuestran emisión y redacción en los escenarios concretos de la matriz. No hay evidencia de ingestión por collector, regla, receptor ni latencia/SLA; además, varios modos/fronteras de fallo enumerados por C3 no están cubiertos exhaustivamente. Requiere `CollectorAcceptance-<environment>` y cobertura adicional de los modos no probados para completar el criterio. |
| C4 — Agotamiento de cuota y alarma externa | **BLOCKED** | `CuotaExhaustionEventIntegrationTest` pasó para los cuatro limitadores locales y comprueba rechazo/evento estructurado. No se probó que un collector genere y entregue la notificación. Requiere `CollectorAcceptance-<environment>`. |
| C5 — Redacción de secretos | **PASS** | `SecretRedactionIntegrationTest` ejercita canarios y comprueba los eventos del appender y la respuesta HTTP, incluyendo ausencia de throwable en eventos de proveedor. Incluido en `clean verify`. El alcance de PASS corresponde a los canales y fixtures enumerados en la matriz. |
| C6 — JSON por ambiente, destino y retención | **BLOCKED** | `ObservabilityProfileConfigurationTest` serializa y parsea logs JSON para `dev`, `staging`, `prod` y `test`, y verifica configuración de consola/environment. El destino central, filtros/notificaciones y purga/retención son externos y no hay collector ni evidencia de aceptación por ambiente. |

## Pruebas y ejecución

La suite completa real reportada ejecutó con éxito las suites de observabilidad, WireMock, SMTP
falso y encoder Logstash. El total de 122 omitidos corresponde a pruebas PostgreSQL/Testcontainers
sin Docker; no sustituye las verificaciones de collector, que son externas por decisión del usuario.
La matriz `SCRUM-56-tests.md` identifica las pruebas locales y el artefacto externo requerido.

## Riesgos residuales y acciones de cierre

- C3/C4/C6 solo pueden completarse con configuración real del collector por ambiente y evidencia de
  ingestión, regla/entrega de alertas, destino y retención/purga, usando el SLA y plazo aprobados.
- La matriz limita explícitamente lo demostrado por pruebas de proveedores: no inferir cobertura de
  timeout, interrupción, conexión o respuesta malformada a partir de pruebas 503 de un adaptador.
- 122 pruebas de PostgreSQL quedaron omitidas localmente por Docker ausente; revisar CI con Docker
  cuando se necesite aceptación de esas suites.

No se editó código durante esta verificación. Los estados BLOCKED son aceptación externa incompleta,
no fallos de aserción de la ejecución local.
