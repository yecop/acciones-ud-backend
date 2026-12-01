# SCRUM-56 — Criterios de aceptación verificables

Los criterios C3, C4 y C6 se separan entre entrega de aplicación y aceptación operacional externa.
Por decisión explícita de alcance del usuario —“Solo JSON stdout, collector y retención externos”—
la aceptación del collector, destino, entrega de alertas y retención se difiere fuera de SCRUM-56.
Este PR no declara esa operación externa implementada ni aceptada. Cada criterio de aplicación se
demuestra con sus tests del repositorio.

| ID | Criterio verificable | Evidencia esperada |
|---|---|---|
| C1 | Cada petición HTTP recibe UUID `X-Trace-Id` válido (generado o validado), lo devuelve en respuesta y los logs de aplicación de esa petición incluyen el mismo `traceId`. El filtro limpia/restaura MDC ante éxito y excepción. | `TraceIdStructuredLogIntegrationTest` inspecciona header, eventos JSON, error y petición posterior en el mismo hilo. |
| C2 | Cada ejecución de los seis métodos programados (cotizaciones EE. UU./internacional, evaluación de alertas, reconciliación Alpaca, reintento de altas y reintento de notificaciones) crea un `traceId` antes del caso de uso, lo conserva en logs/eventos y restaura/limpia MDC al terminar. Cada fallo inesperado emite `process.execution.failed` y conserva clase de excepción y hasta cinco frames internos sin mensaje/causa; para fallo provider conserva solo tipo de excepción. Los listeners síncronos conservan la traza del evento o emisor. | `CriticalSchedulerTraceIntegrationTest` invoca cada método con éxito y fallo; verifica UUID, diagnóstico seguro en logs, evento de fallo con el mismo UUID y MDC restaurado tras ambos. |
| C3 | Una falla HTTP/provider —no 2xx, timeout, interrupción, error de conexión o respuesta malformada/inválida— emite `event=provider.request.failed` con `environment`, `provider`, `operation`, `outcome`, `timestamp` y traceId. Cubre las fronteras listadas en la matriz y los modos expresamente probados; un fallback no suprime el evento. La ingestión y alarma del collector son aceptación operacional diferida fuera de SCRUM-56. | Tests locales de fronteras indicados en `SCRUM-56-tests.md`. La prueba `CollectorAcceptance-<environment>` queda como tarea operacional posterior, no como requisito de cierre de este PR. |
| C4 | Un rechazo por cuota local emite `event=provider.quota.exhausted` con ambiente, proveedor, operación, timestamp y traceId, y la llamada sigue rechazada. El evento y el log ERROR están limitados a una emisión por instancia/proveedor cada 10 segundos; múltiples rechazos dentro del intervalo no producen eventos adicionales. Cubre Alpaca, Alpha Vantage, Finnhub y Polygon. La alarma entregada por collector es aceptación operacional diferida fuera de SCRUM-56. | `CuotaExhaustionEventIntegrationTest` hace varios rechazos consecutivos y uno al cumplir 10 segundos en cada limitador; verifica cantidades de eventos y contadores. |
| C5 | Contraseñas, access/refresh/MFA tokens, API keys/secrets, Authorization/cabeceras, URLs con parámetros secretos, payloads/cuerpos, mensajes externos y cadenas de causa/stacktrace de un error provider no aparecen en ningún log/appender exportado ni en la respuesta HTTP. Los errores provider se registran como evento seguro sin `Throwable` y con tipo únicamente. Los errores internos conservan tipo y hasta cinco frames, sin mensaje ni causa, junto con método y plantilla de ruta HTTP segura. | `GlobalExceptionHandlerIntegrationTest` captura diagnóstico interno y verifica tipo/frames/ruta sin el mensaje; `SafeExceptionDiagnosticsTest` diferencia interno/provider; `SecretRedactionIntegrationTest` inyecta canarios provider y comprueba appender y respuesta. |
| C6 | En perfiles `dev`, `staging`, `prod`, `test`, la app emite JSON a stdout con `application`, `environment` controlado y traceId cuando corresponda; no crea archivo/appender alterno. El destino del collector y la retención por ambiente se difieren fuera de SCRUM-56 por decisión de alcance del usuario. | `ObservabilityProfileConfigurationTest` valida cuatro perfiles y rechazo de `ACCIONESUD_ENVIRONMENT` ausente/inválido. Destino/retención se validan posteriormente en `CollectorAcceptance-<environment>`. |

## Aceptación operacional diferida fuera de esta tarea

- C1, C2, C5 y la entrega productora de aplicación de C3/C4/C6 se demuestran con pruebas del repositorio.
- El collector, su ingestión/reglas/notificaciones, los destinos y la retención por ambiente no son
  alcance de este PR conforme a la decisión de usuario indicada arriba. Permanecen **DIFERIDOS**, no
  implementados ni aceptados; el responsable operacional debe adjuntar `CollectorAcceptance-<environment>`
  en la tarea posterior correspondiente.
- El test externo recibe el valor esperado de destino y plazo desde la configuración aprobada de ese
  ambiente; este ADR no inventa vendor, URL, receptor ni duración.
- La retención del historial transaccional regulado por SAD RF-22 no sustituye la retención de logs.
