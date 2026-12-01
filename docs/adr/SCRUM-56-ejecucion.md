# SCRUM-56 — ejecución y verificación local

Fecha: 2026-11-30

## Ejecución local

- `./mvnw -B -DskipTests test-compile`: BUILD SUCCESS; compiló 489 fuentes principales y 91 de test.
- `./mvnw -B -Dtest=HexagonalArchitectureTest,CriticalSchedulerTraceIntegrationTest,CuotaExhaustionEventIntegrationTest,ObservabilityProfileConfigurationTest,SecretRedactionIntegrationTest test`: BUILD SUCCESS, **11 tests, 0 fallos, 0 errores, 0 omitidos**.
- `AUTH_JWT_SECRET=acciones-ud-test-only-key-no-service-credential ./mvnw -B clean verify`: BUILD FAILURE, **637 tests, 6 fallos, 147 errores, 122 omitidos**. Esta ejecución se hizo antes de restaurar íntegramente los YAML de perfil, que fueron accidentalmente sobrescritos durante la edición; por tanto, sus errores de carga de contexto/configuración no representan el árbol actual. También aparecieron restricciones del sandbox: Mockito inline no pudo auto-adjuntar el agente en JDK 21, sockets locales fueron bloqueados para WireMock/HttpServer y PostgreSQL se omitió por falta de Docker. Este resultado no es un pase de CI y debe repetirse sobre el árbol actual en la ejecución escalada.
- Una ejecución previa sin `AUTH_JWT_SECRET` sintético tuvo fallos de arranque (`SecretKeySpec: Empty key`); no es un secreto real. La configuración CI usa una clave fija de pruebas y `ACCIONESUD_ENVIRONMENT=test`.

## Cobertura local

La suite dirigida pasa correlación de éxito/fallo para los seis schedulers, restauración de MDC, eventos de cuotas para Alpaca/Alpha Vantage/Finnhub/Polygon, redacción de excepción/provider en `GlobalExceptionHandler`, coherencia y validación de environment, y ArchUnit.

Las pruebas de WireMock existentes y la nueva prueba de Mercado que valida una respuesta HTTP fallida no pudieron completar una ejecución confiable dentro del sandbox por restricciones de sockets. Deben repetirse en la ejecución escalada/CI. La prueba HTTP nueva cubre respuesta 503 absorbida y canarios en URL/cuerpo; la prueba Stripe de canarios queda en `StripePasarelaAdapterTest`.

## Aceptación operacional diferida por decisión de alcance

El usuario decidió: “Solo JSON stdout, collector y retención externos”. El collector, destino, reglas/notificaciones y retención no se configuran en esta tarea; se difieren explícitamente a trabajo operacional posterior y no se declaran aceptados en este PR.

## Reejecución dirigida de fronteras (2026-11-30)

Comando ejecutado en `/tmp/opencode/scrum56`:

```text
./mvnw -B -Dtest=ObservabilityProfileConfigurationTest,AlpacaBrokerFailureEventIntegrationTest,AdaptadorInternacionalDatosTest,AlpacaOrdenesWireMockTest,StripePasarelaAdapterTest,StripeSuscripcionesAdapterTest,CanalCorreoSmtpAdapterTest test
```

Resultado: **BUILD FAILURE; 21 tests, 0 failures, 12 errors, 0 skipped**. Los errores son `SocketException: Operation not permitted` al crear servidores locales WireMock, `HttpServer` o SMTP dentro del sandbox; no equivalen a fallos de aserción ni permiten validar las pruebas dependientes de red. `testCompile` terminó correctamente. `ObservabilityProfileConfigurationTest` ejecutó **3 tests, 0 failures, 0 errors**, incluido el encoder real que serializa y parsea eventos por los cuatro ambientes con detección estricta de claves duplicadas.

Debe repetirse con sockets habilitados la suite indicada completa, en particular `AlpacaBrokerFailureEventIntegrationTest`, `ProveedorFailureEventIntegrationTest`, `AdaptadorInternacionalDatosTest`, `AlpacaOrdenesWireMockTest`, `StripePasarelaAdapterTest`, `StripeSuscripcionesAdapterTest` y `CanalCorreoSmtpAdapterTest`. La prueba SMTP de evento usa un sender falso; la clase también contiene una prueba de conexión SMTP con servidor local y por ello requiere sockets. No marcar como PASS la cobertura C3 local hasta ejecutar las pruebas bloqueadas. C3/C4/C6 externo sigue pendiente de evidencia real del collector según la sección anterior.

## Correcciones tras verificación escalada (2026-12-01)

La ejecución escalada del árbol previo reportó **693 tests, 2 failures, 0 errors, 122 skipped**. No fue PASS y se pidió volver a F4 para corregir dos tests. En `ConfigPerfilesTest.prodFallaSiFaltaElSecretoJwt` añadí `AUTH_JWT_SECRET=` como propiedad explícita vacía, que prevalece sobre una variable de entorno sintética establecida para CI y prueba efectivamente la ausencia de secreto. `CuotaExhaustionEventIntegrationTest` ya no busca `timestamp` en MDC: serializa cada evento con el `LogstashEncoder` de `logback-spring.xml` y parsea JSON con detección estricta de claves duplicadas, verificando timestamp y environment.

Verificación dirigida posterior a esos cambios:

```text
./mvnw -B -Dtest=ConfigPerfilesTest#prodFallaSiFaltaElSecretoJwt,CuotaExhaustionEventIntegrationTest test
```

Resultado: **BUILD SUCCESS; 2 tests, 0 failures, 0 errors, 0 skipped**.

## Verificación completa del árbol actual (2026-12-01)

Comando ejecutado fuera del sandbox con una clave JWT sintética, sin credenciales reales:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B clean verify
```

Resultado: **BUILD SUCCESS; 693 tests, 0 failures, 0 errors, 122 skipped**. Las suites de observabilidad, WireMock, SMTP falso y arquitectura se ejecutaron. Las pruebas PostgreSQL/Testcontainers quedaron omitidas localmente por falta de Docker; el workflow CI exige que se ejecuten en GitHub.

La aceptación completa de alarmas entregadas, destinos y retención continúa externa y no se declara verificada: no hay collector ni ambiente desplegado configurado en el repositorio.

## Correcciones solicitadas por CI del PR #34 (2026-12-01)

El primer CI ejecutó 774 tests y detectó dos fallos: la prueba de Alpaca recibía `ResourceAccessException` en vez de la respuesta 503 esperada del WireMock; y el `ListAppender` de Logback leía perezosamente el MDC después de restaurarlo al cerrar `ProcessTrace`. Para estabilizar el límite HTTP, `AlpacaBrokerFailureEventIntegrationTest` usa un servidor HTTP local en loopback con respuesta 503 determinista. `CriticalSchedulerTraceIntegrationTest` captura cada evento con `prepareForDeferredProcessing()` en el instante de emisión.

Prueba dirigida posterior a la corrección:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B -Dtest=AlpacaBrokerFailureEventIntegrationTest,CriticalSchedulerTraceIntegrationTest test
```

Resultado: **BUILD SUCCESS; 3 tests, 0 failures, 0 errors, 0 skipped**.

Verificación completa posterior a la corrección:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B clean verify
```

Resultado: **BUILD SUCCESS; 693 tests, 0 failures, 0 errors, 122 skipped**. Las pruebas PostgreSQL/Testcontainers se omitieron por falta de Docker local. CI de GitHub debe volver a ejecutarse al subir esta corrección.

El segundo CI confirmó que las aserciones aún dependían del nivel efectivo `INFO` del logger. Se fija temporalmente el nivel en la prueba que verifica eventos exitosos y se restaura al finalizar. La suite completa se repitió después de ese ajuste con el mismo comando: **BUILD SUCCESS; 693 tests, 0 failures, 0 errors, 122 skipped**. La ejecución local no sustituye el CI, que debe repetirse con este último commit.

## Cambios solicitados en revisión del PR #34 (2026-12-01)

Se movió `ObservabilityEvents.quotaExhausted` después del control de intervalo en `emitirAlarma`; así, tanto el evento estructurado como el log ERROR se emiten como máximo una vez cada 10 segundos por instancia/proveedor. `CuotaExhaustionEventIntegrationTest` realiza tres rechazos dentro del intervalo y uno al cumplirse 10 segundos para cada uno de los cuatro limitadores; verifica conteo de eventos y `alarmasEmitidas`.

Prueba dirigida:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B -Dtest=CuotaExhaustionEventIntegrationTest test
```

Resultado: **BUILD SUCCESS; 1 test, 0 failures, 0 errors, 0 skipped**.

Verificación completa después de incorporar el pull de main y este cambio:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B clean verify
```

Resultado: **BUILD SUCCESS; 774 tests, 0 failures, 0 errors, 155 skipped**. Las omitidas son suites PostgreSQL/Testcontainers por Docker no disponible localmente. El CI de GitHub posterior al push debe confirmar la rama actualizada.

Al fortalecer la aserción del log legacy, una reejecución completa detectó que el appender contaba también los cuatro logs INFO de inicialización; el test fue corregido para contar solo los mensajes `ALARMA_CUOTA_`. La ejecución dirigida posterior pasó (**1 test, 0 failures, 0 errors, 0 skipped**). El CI completo del commit corregido sigue siendo la verificación final de la rama.

## Cambios solicitados en revisión del PR #34: diagnóstico interno (2026-12-01)

La revisión aceptó el rate limit de cuota, pero señaló que eliminar todos los stacktraces impedía diagnosticar errores internos. `SafeExceptionDiagnostics` registra para errores internos el tipo y hasta cinco frames (`clase.método#línea`), sin mensaje, causa ni objeto `Throwable`; errores de proveedor registran solo el tipo. `GlobalExceptionHandler` añade método y plantilla de ruta segura. Schedulers/listeners usan el mismo diagnóstico; Stripe registra solo tipo al rechazar webhooks.

Pruebas dirigidas con clave JWT sintética:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B -Dtest=GlobalExceptionHandlerIntegrationTest,CriticalSchedulerTraceIntegrationTest,SecretRedactionIntegrationTest,SafeExceptionDiagnosticsTest test
```

Resultado: **BUILD SUCCESS; 11 tests, 0 failures, 0 errors, 0 skipped**.

Verificación completa escalada:

```text
AUTH_JWT_SECRET=scrum56-test-only-no-service-credential ./mvnw -B clean verify
```

Resultado: **BUILD SUCCESS; 776 tests, 0 failures, 0 errors, 155 skipped**. Los omitidos son pruebas PostgreSQL/Testcontainers que requieren Docker local. Esta ejecución no reemplaza los checks remotos del commit pendiente de push.

El registro en Jira de que collector, destinos, reglas de alarma y retención se difieren a SCRUM-57 sigue pendiente: esta sesión no dispone de integración Jira conectada. Texto propuesto para SCRUM-56 y SCRUM-57: “La aceptación operacional de ingestión, destinos, reglas/notificación de alarmas y retención/purga del collector queda diferida de SCRUM-56 y se dará seguimiento en SCRUM-57; SCRUM-56 entrega el productor JSON/eventos y no declara validada la aceptación externa”. No se afirma que Jira haya sido actualizado.
