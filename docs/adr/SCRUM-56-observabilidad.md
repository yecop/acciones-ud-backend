# ADR SCRUM-56: observabilidad, alarmas y retención

- **Estado:** Propuesto para revisión
- **Fecha:** 2026-11-30
- **Contexto:** SCRUM-56; SAD, sección 10 (asuntos abiertos), y planDePruebas, sección 7
- **Identidad del trabajo:** SCRUM-56 es la tarea del plan de trabajo del proyecto, no la issue GitHub #56.

## Contexto observado en la rama

- `TraceIdFilter` acepta UUID en `X-Trace-Id`, genera uno si falta o es inválido, lo devuelve en la respuesta y lo pone en MDC. `TraceIdIntegrationTest` verifica esas rutas y una respuesta 401.
- `logback-spring.xml` incluye MDC y JSON solo en `prod`; en `dev`, `staging` y `test` emite texto plano. Todos los perfiles escriben a consola. No hay destino central ni configuración de retención.
- Actuator expone `health,info` únicamente.
- `LimitadorCuotaTokenBucketAdapter` registra `ERROR` con `ALARMA_CUOTA_<PROVEEDOR>` cuando se rechaza una llamada por superar el tope, con máximo una alarma por proveedor cada 10 segundos.
- `MercadoHttpClient` registra la URL y `e.getMessage()` en errores. Algunos proveedores codifican API keys en la query string, de modo que URL/causa pueden filtrar credenciales.
- La revisión de todos los clientes outbound encuentra llamadas a Alpaca Broker, Alpaca Market Data/órdenes, Alpha Vantage, Finnhub, Polygon, Stripe recargas/suscripciones y SMTP. `StripePasarelaAdapter.ErrorStripe.toString()` incluye el `message` externo; `GlobalExceptionHandler` registra el throwable completo. Los adaptadores de pagos/auth propagan causas y varios schedulers escriben `e.getMessage()` o stacktrace.
- Tareas `@Scheduled` observadas: actualizador de cotizaciones, evaluación de alertas, reconciliación Alpaca, reintento de altas y reintento de notificaciones. Solo evaluación de alertas y reintento de altas ponen un UUID en MDC; el resto no tiene traza de ejecución. No hay `@Async` en el código actual; los listeners de eventos son síncronos.
- SAD RF-21 requiere logs centralizados y análisis de eventos para alarmas. EC-09 espera alarma ante agotamiento de cuota; EC-10 propone alarma ante patrón anómalo y asociación con traceId. La sección 10 deja sin elegir plataforma. El plan de pruebas recomienda Grafana Loki y Prometheus como alternativas libres para logs, trazas y alarmas.

## Decisión propuesta

1. **Correlación:** mantener `X-Trace-Id` como UUID de interacción HTTP. Todo log de aplicación sincronizado con la petición usa el valor validado/generado por `TraceIdFilter`. Cada ejecución de los seis métodos `@Scheduled` críticos listados arriba crea un UUID de ejecución antes de llamar al caso de uso y restaura/limpia MDC al terminar; cada fallo inesperado emite el identificador junto con `process.execution.failed`. Un listener síncrono conserva la traza del contexto emisor y, si no hay MDC, usa el `traceId` de `MetadatosEvento`; cualquier futuro salto asíncrono debe transportar traceId explícitamente. No propagar MDC implícitamente entre hilos. El filtro y cada wrapper de tarea restauran/limpian MDC con `finally`.
2. **Formato y salida:** emitir JSON estructurado a stdout en todos los perfiles (`dev`, `staging`, `prod`, `test`), con campos `timestamp`, `level`, `logger`, `message`, `application`, `environment` y `traceId` si existe. `environment` se lee de una propiedad explícita `ACCIONESUD_ENVIRONMENT` y debe ser uno de `dev|staging|prod|test`; el valor ausente/inválido falla en perfiles desplegados y `test` lo fija explícitamente. Tests pueden capturar el appender sin depender de un collector. No escribir archivos de log dentro del contenedor.
3. **Destino externo:** la aplicación escribe JSON estructurado solo a stdout. Un collector externo configurado por ambiente recibe esos eventos, los dirige al destino que establezca el ambiente, conserva logs durante el período configurado allí y aplica reglas/notificaciones. No se agregan Loki, Prometheus, Alertmanager, agente, almacenamiento ni endpoint de destino al repositorio. No se selecciona proveedor, nube ni credenciales.
4. **Fallos, cuotas y procesos:** emitir eventos JSON con campos estables `event`, `environment`, `provider` (para proveedores), `operation`, `outcome`, `timestamp` y `traceId`. Cada intento outbound fallido o respuesta inválida emite `provider.request.failed` antes de fallback/reintento, cubriendo Alpaca Broker, Alpaca Market Data/órdenes, Alpha Vantage, Finnhub, Polygon, Stripe recargas/suscripciones y SMTP. La matriz debe cubrir para cada frontera outbound los tipos de fallo que esa integración puede producir y verificar que el fallback no los oculta. Un rechazo por cuota local emite `provider.quota.exhausted` al mismo ritmo que la alarma legacy: como máximo una vez cada 10 segundos por instancia/proveedor; los rechazos dentro del intervalo no emiten otro evento estructurado ni otro log ERROR. Aplica a Alpaca, Alpha Vantage, Finnhub y Polygon, aunque no se envíe request HTTP. Un fallo inesperado en cualquiera de los seis métodos programados emite `process.execution.failed` con `operation` que identifica al método/job y `outcome` categorizado. Los campos categóricos no contienen URL, excepción ni texto provider. Puede conservarse `ALARMA_CUOTA_*` como marcador temporal, pero no sustituye el campo estructurado `event`. El collector externo aplica filtros y notifica; su regla/notificación se acepta por prueba externa dentro del SLA aprobado para ese ambiente.
5. **Secretos:** prohibir registrar headers de autenticación, tokens, contraseñas, API keys, payloads crudos y URLs que puedan contener secretos. En errores de proveedor registrar solo nombre lógico, operación, status/código categorizado, tipo de excepción y traceId. No registrar URL completa, cuerpo/mensaje externo ni causa. Los eventos provider/process no reciben `Throwable`. `GlobalExceptionHandler` registra excepciones de proveedores/procesos mediante resumen seguro sin stacktrace ni cadena de causas; conserva el stacktrace únicamente para errores internos que no deriven de un proveedor y sin datos sensibles. Redactar mensajes de error externo con allowlist, no con regex parcial.
6. **Retención y destinos:** son configuración/responsabilidad del collector externo por ambiente. Este repositorio no puede validar URL de destino, período de retención, ingestión ni purga del backend. No se fija duración porque SAD/criterios no indican plazo y el collector queda fuera del repositorio. La retención del historial de transacciones regulado por SAD RF-22 es otro dato y no se sustituye por retención de logs.
7. **Acceso a observabilidad:** no se expone endpoint nuevo de métricas. `health` e `info` conservan el acceso actual. No incluir valores de configuración sensibles en health/info.

## Consecuencias

- La correlación puede verificarse en logs capturados localmente y comprobarse de extremo a extremo en el collector del ambiente.
- La aplicación puede probar la estructura y redacción de los eventos localmente; no puede probar entrega de alertas, destino ni retención sin collector/backend configurado.
- El collector debe configurar, por ambiente, el destino, las reglas de filtrado de `provider.request.failed` y `provider.quota.exhausted`, el receptor de notificación y el plazo de retención.
- La prueba de aceptación externa contra el collector real pertenece a una tarea operacional posterior; este PR no declara satisfecho destino, retención ni entrega de alarmas externas.
- Los errores de proveedor actualmente pueden imprimir URLs y mensajes externos; esta vía de filtración requiere corrección y tests negativos antes de activar logs centralizados.
- La aceptación de la aplicación y la aceptación operacional se separan: la suite del repositorio demuestra eventos JSON producidos y sin secretos; un test externo con collector real demuestra ingestión, regla, notificación, destino y purga. Estos aspectos operacionales se difieren explícitamente fuera de SCRUM-56 y no se afirman como implementados o aceptados por este PR.

## Alternativas consideradas

- **Agregar Loki/Prometheus/Alertmanager al repositorio:** descartado por decisión del usuario; collector y retención son externos.
- **Solo log `ERROR` libre-forma para alarma:** descartado porque no normaliza fallos generales ni facilita filtros fiables del collector. Se conserva el marcador de cuota solo por compatibilidad.
- **Logs a archivo en la app:** descartado porque contenedores y ambientes no comparten almacenamiento/rotación y se fragmentaría la correlación.

## Diferimiento explícito de aceptación operacional

Decisión explícita de alcance del usuario: **“Solo JSON stdout, collector y retención externos”**. Por tanto, el collector, el destino, las reglas/notificaciones operativas y la retención se difieren fuera de SCRUM-56 y de este PR; no se declaran implementados ni aceptados aquí. SCRUM-56 entrega y prueba el productor de JSON/eventos en la aplicación. El responsable de cada ambiente deberá proporcionar configuración y ejecutar `CollectorAcceptance-<environment>` con destino, SLA y plazo aprobados para cerrar la aceptación operacional diferida. No se inventan proveedor, URL, receptor ni duración.

## Revisión adversarial (ronda 1)

| ID | Severidad | Hallazgo | Cambio marcado |
|---|---|---|---|
| A1 | CRÍTICO | `MercadoHttpClient` imprime URLs con `apikey`/`token` y el mensaje de la excepción; hay más clientes provider con logs/cause no normalizados. | D4 enumera todos los clientes y D5 prohíbe URL/mensaje/cause; C5/matriz exigen canarios por adaptador. |
| A2 | CRÍTICO | `provider.request.failed` no existe y hay fallas absorbidas como `Optional.empty`, así que collector nunca detecta esos errores. | D4 exige evento en cada frontera outbound antes de fallback/reintento; test parametrizado por proveedor/status/timeout/respuesta inválida. |
| A3 | MAYOR | Cuota solo se registra como string legacy y sin trace de ejecución. | D1/D4 exigen UUID para los cuatro limitadores, evento estructurado con campos y prueba de cuota por provider; cambio de revisión: evento estructurado comparte el rate limit de 10 s con la alarma legacy. |
| A4 | MAYOR | Tres jobs críticos carecen de MDC; actualizador/reconciliador pueden imprimir Throwable/mensaje provider. | D1 y D4 especifican UUID y fallo estructurado para los seis métodos `@Scheduled`; test invoca cada uno y revisa limpieza MDC. |
| A5 | CRÍTICO | `GlobalExceptionHandler` añade stacktrace completo; Stripe recargas registra `ErrorStripe.message`; tests solo de appender provider no cubrían handler. | D5 define resumen seguro sin cause; C5/matriz ejercitan endpoint+logger handler, response/error object y todos los canales. |
| A6 | MAYOR | Log JSON/env y structured event se limitaban a `prod`; `environment` no tenía una fuente de configuración contractual. | D2 fija `ACCIONESUD_ENVIRONMENT` enumerado; C6/matriz verifican cuatro perfiles y fallan ante valor ausente/inválido. |
| A7 | BLOQUEO EXTERNO | C3/C4/C6 no son PASS ejecutando solo pruebas de aplicación; no existe collector/config/ambiente ni período/destino acordados. | Decisión de alcance registrada: collector/destino/notificación/retención se difieren explícitamente a tarea operacional; este PR solo acepta el productor local y no afirma aceptación externa. |
