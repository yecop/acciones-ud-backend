# SCRUM-56 — Criterios de aceptación verificables

Los criterios C3, C4 y C6 tienen una parte de aplicación y otra externa. Las pruebas locales solo
verifican que la aplicación emite eventos JSON correctos. El criterio completo exige artefacto real
de `CollectorAcceptance-<environment>`; no se marca PASS por tener un appender o README.

| ID | Criterio verificable | Evidencia esperada |
|---|---|---|
| C1 | Cada petición HTTP recibe UUID `X-Trace-Id` válido (generado o validado), lo devuelve en respuesta y los logs de aplicación de esa petición incluyen el mismo `traceId`. El filtro limpia/restaura MDC ante éxito y excepción. | `TraceIdStructuredLogIntegrationTest` inspecciona header, eventos JSON, error y petición posterior en el mismo hilo. |
| C2 | Cada ejecución de los seis métodos programados (cotizaciones EE. UU./internacional, evaluación de alertas, reconciliación Alpaca, reintento de altas y reintento de notificaciones) crea un `traceId` antes del caso de uso, lo conserva en logs/eventos y restaura/limpia MDC al terminar. Cada fallo inesperado emite `process.execution.failed`. Los listeners síncronos conservan la traza del evento o emisor. | `CriticalSchedulerTraceIntegrationTest` invoca cada método con éxito y fallo; verifica UUID en logs, evento de fallo con el mismo UUID y MDC restaurado tras ambos. |
| C3 | Una falla HTTP/provider —no 2xx, timeout, interrupción, error de conexión o respuesta malformada/inválida— emite `event=provider.request.failed` con `environment`, `provider`, `operation`, `outcome`, `timestamp` y traceId. Cubre Alpaca Broker, Alpaca Market Data/órdenes, Alpha Vantage, Finnhub, Polygon, Stripe recargas/suscripciones y SMTP; un fallback no suprime el evento. El collector alerta dentro del SLA aprobado para el ambiente. | Local: `ProveedorFailureEventIntegrationTest` cubre cada frontera y los modos de fallo que admite. Externo: `CollectorAcceptance-<environment>` verifica ingestión, regla, receptor y latencia contra SLA configurado. Sin SLA aprobado o evidencia externa, C3 completo BLOCKED. |
| C4 | Un rechazo por cuota local emite `event=provider.quota.exhausted` con ambiente, proveedor, operación, timestamp y traceId de petición/ejecución; la llamada sigue rechazada. Cubre limitadores Alpaca, Alpha Vantage, Finnhub y Polygon. El collector alerta según configuración. | Local: `CuotaExhaustionEventIntegrationTest` fuerza rechazo por cada limitador. Externo: `CollectorAcceptance-<environment>` prueba regla y notificación. Sin evidencia externa, C4 completo BLOCKED. |
| C5 | Contraseñas, access/refresh/MFA tokens, API keys/secrets, Authorization/cabeceras, URLs con parámetros secretos, payloads/cuerpos, mensajes externos y cadenas de causa/stacktrace de un error provider no aparecen en ningún log/appender exportado ni en la respuesta HTTP. Los errores provider se registran como evento seguro sin `Throwable`. | `SecretRedactionIntegrationTest` inyecta canarios en query/header/body/respuesta/causa y compara JSON serializado, mensajes, MDC, respuesta HTTP y todos los eventos appender, incluido `GlobalExceptionHandler`. |
| C6 | En perfiles `dev`, `staging`, `prod`, `test`, la app emite JSON a stdout con `application`, `environment` controlado y traceId cuando corresponda; no crea archivo/appender alterno. En cada ambiente desplegado, el collector externo tiene destino, filtros/notificaciones y retención configurados y demuestra ingestión y purga al plazo configurado. | Local: `ObservabilityProfileConfigurationTest` valida cuatro perfiles y rechazo de `ACCIONESUD_ENVIRONMENT` ausente/inválido. Externo: `CollectorAcceptance-<environment>` registra destino, alerta, retención/purga. Sin configuración/evidencia externa, C6 completo BLOCKED. |

## Estado de aceptación externa

- C1, C2 y la parte local de C3–C6 se demuestran con pruebas del repositorio.
- Los componentes collector de C3/C4 y la configuración destino/retención de C6 no están disponibles
  en este repositorio ni fueron especificados por proveedor/plazo. Quedan **BLOCKED**, no PASS, hasta
  que el responsable del ambiente adjunte evidencia de `CollectorAcceptance-<environment>`.
- El test externo recibe el valor esperado de destino y plazo desde la configuración aprobada de ese
  ambiente; este ADR no inventa vendor, URL, receptor ni duración.
- La retención del historial transaccional regulado por SAD RF-22 no sustituye la retención de logs.
