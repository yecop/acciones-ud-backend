# SCRUM-56 — Matriz criterio → test

| Criterio | Test | Datos/escenario | Aserciones principales |
|---|---|---|---|
| C1 | `TraceIdStructuredLogIntegrationTest` (MockMvc + appender Logback) | Header válido, sin header, respuesta 401/5xx y otra petición en el mismo hilo | Header/JSON devuelven el mismo UUID; no hereda ID; JSON válido; MDC limpio/restaurado. |
| C2 | `CriticalSchedulerTraceIntegrationTest` | Invocar en éxito y fallo los seis métodos `@Scheduled`: cotizaciones US, cotizaciones internacionales, alertas, reconciliación, altas y reintento notificaciones | Cada ejecución crea UUID antes del caso de uso; fallo emite `process.execution.failed`; logs de error interno incluyen tipo y frames limitados sin mensaje/causa; MDC se restaura/limpia. Eventos síncronos conservan `MetadatosEvento.traceId`. |
| C3 local | `ProveedorFailureEventIntegrationTest` | WireMock 503 para Alpaca Market Data, invocado con provider explícito `alpaca_market_data`; comprueba metadata y canarios URL/body. |
| C3 local | `AlpacaBrokerFailureEventIntegrationTest` | WireMock 503 en creación de cuenta Broker Alpaca; comprueba `alpaca_broker` / `account.create`, status categórico, traceId, sin cause ni canarios. |
| C3 local | `AlpacaOrdenesWireMockTest.falloHttpDeAlpacaOrdersEmiteEventoConProveedorYOperacionSinCuerpoNiCredenciales` | WireMock 503 de Alpaca Orders; comprueba `alpaca_orders` / `orders.http`, status categórico, traceId y ausencia de cuerpo/credenciales. |
| C3 local | `AdaptadorInternacionalDatosTest.erroresDeAlphaFinnhubYPolygonEmitenEventosAntesDelFallbackSinFiltrarCredenciales` | Alpha Vantage 503, Finnhub con respuesta inválida y Polygon 503 durante failover; comprueba evento por proveedor/operación y ausencia de canarios. |
| C3 local | `StripePasarelaAdapterTest` (test de fallo/canarios) | Fallo de Stripe recargas simulado por WireMock; comprueba provider y redacción. |
| C3 local | `StripeSuscripcionesAdapterTest.falloHttpDeStripeSuscripcionesEmiteEventoSinMensajeNiCausaExterna` | Stripe suscripciones 500 con mensaje canario; comprueba `stripe_subscriptions` / `checkout.create`, traceId y ausencia de cause/secreto. |
| C3 local | `CanalCorreoSmtpAdapterTest.falloSmtpEmiteEventoCategorizadoSinTextoExternoNiCausa` | `MailSendException` sintética; comprueba `smtp` / `email.send`, outcome, traceId y ausencia de texto/cause. SMTP no usa protocolo HTTP ni WireMock. |
| C3 modos adicionales | Suites de cada adaptador indicadas arriba | Sólo quedan demostrados los escenarios descritos por cada test; 4xx, timeout, interrupción, error de conexión y respuesta malformada no se deben inferir si no están expresamente cubiertos por un test. La suite WireMock debe ejecutarse con sockets habilitados. | No se declara cobertura universal de todos los modos de fallo por frontera a partir de una única prueba 5xx. |
| C3 externo diferido | `CollectorAcceptance-<environment>` (tarea operacional posterior) | Evento sintético `provider.request.failed` emitido en ambiente de prueba usando su collector configurado y SLA aprobado | Ingestión, regla activa, notificación y latencia. Diferido fuera de SCRUM-56 por decisión explícita del usuario; no se declara aceptado aquí. |
| C4 | `CuotaExhaustionEventIntegrationTest.limitaEventosDeAlarmaAUnEventoPorProveedorCadaDiezSegundos` | Token bucket/reloj controlado para cada limitador: tres rechazos dentro de 10 s y otro al cumplirlo | Dentro del intervalo solo hay un evento estructurado y un log ERROR por proveedor; al cumplir 10 s se permite la segunda emisión. Comprueba los cuatro proveedores, traceId, operation, outcome, JSON, contadores y que toda llamada rechazada siga rechazada. |
| C4 externo diferido | `CollectorAcceptance-<environment>` (tarea operacional posterior) | Evento sintético `provider.quota.exhausted` en ambiente de prueba | Regla del collector genera notificación y conserva traceId. Diferido explícitamente fuera de SCRUM-56; no se declara aceptado aquí. |
| C5 interno | `GlobalExceptionHandlerIntegrationTest.responde500SinExponerDetalleInterno` | Excepción interna de prueba en `/api/v1/test/error` | Log contiene método, plantilla de ruta, tipo y frames limitados; no contiene el mensaje ni adjunta `Throwable`; respuesta sigue ocultando detalle. |
| C5 seguro | `SafeExceptionDiagnosticsTest` y `SecretRedactionIntegrationTest` | Excepción interna con mensaje/causa y error provider con canarios | Interno conserva solo clase y hasta cinco frames; provider solo tipo. No aparecen mensaje, causa, stack provider ni canarios. |
| C5 de jobs | `CriticalSchedulerTraceIntegrationTest.seisJobsEmitenFalloCorrelacionadoYRestauranMdc` | Los seis jobs lanzan excepciones internas con mensaje canario | Cada log de error conserva tipo y frames, excluye mensaje y no adjunta `Throwable`; eventos mantienen traceId/evento sin causa. |
| C6 local | `ObservabilityProfileConfigurationTest.encoderSerializaUnEventoJSONUnicoConEnvironmentPorPerfil` | Configura `LogstashEncoder` para dev/staging/prod/test, serializa un evento Logback real por ambiente y parsea con Jackson `STRICT_DUPLICATE_DETECTION` | JSON parseable sin claves duplicadas; timestamp, application, environment, traceId, event y logger presentes; no `@timestamp`; la prueba de configuración existente verifica sólo console appender y ausencia de archivo. |
| C6 externo diferido | `CollectorAcceptance-<environment>` (tarea operacional posterior) | Usar configuración aprobada del ambiente; emitir log/evento sintético y ejecutar prueba de purga | Evidencia de destino, ingestión, filtros, alerta y purga según plazo configurado. Diferido fuera de SCRUM-56; no se declara aceptado aquí. |

## Inventario revisado de proveedores y trabajos

- HTTP/providers: Alpaca Broker, Alpaca Market Data y Alpaca órdenes; Alpha Vantage, Finnhub,
  Polygon; Stripe recargas y Stripe suscripciones; SMTP. Canales SMS/WhatsApp son simulados en el
  repositorio actual; si se reemplazan por integración externa deben añadirse a la prueba parametrizada.
- Cuotas locales: Alpaca, Alpha Vantage, Finnhub y Polygon.
- Jobs `@Scheduled`: actualización cotizaciones US, internacional, evaluación de alertas, reconciliación
  Alpaca, reintento de altas y reintento de notificaciones.
- No hay `@Async` actualmente. Un salto asíncrono añadido luego debe probar propagación explícita de
  traceId; MDC no se copia implícitamente.

## Aceptación operacional diferida

Por decisión explícita del usuario —“Solo JSON stdout, collector y retención externos”— el test externo
no es condición de cierre de este PR. `CollectorAcceptance` queda como artefacto de la tarea operacional
posterior. Las pruebas locales demuestran el productor JSON/eventos y no afirman ingestión, entrega de
alarmas, destino ni retención.
