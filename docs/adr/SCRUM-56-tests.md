# SCRUM-56 — Matriz criterio → test

| Criterio | Test | Datos/escenario | Aserciones principales |
|---|---|---|---|
| C1 | `TraceIdStructuredLogIntegrationTest` (MockMvc + appender Logback) | Header válido, sin header, respuesta 401/5xx y otra petición en el mismo hilo | Header/JSON devuelven el mismo UUID; no hereda ID; JSON válido; MDC limpio/restaurado. |
| C2 | `CriticalSchedulerTraceIntegrationTest` | Invocar en éxito y fallo los seis métodos `@Scheduled`: cotizaciones US, cotizaciones internacionales, alertas, reconciliación, altas y reintento notificaciones | Cada ejecución crea UUID antes del caso de uso; logs lo incluyen; fallo emite `process.execution.failed` sin cause; MDC se restaura/limpia tras éxito y fallo. Eventos síncronos conservan `MetadatosEvento.traceId`. |
| C3 local | `ProveedorFailureEventIntegrationTest` | WireMock 503 para Alpaca Market Data, invocado con provider explícito `alpaca_market_data`; comprueba metadata y canarios URL/body. |
| C3 local | `AlpacaBrokerFailureEventIntegrationTest` | WireMock 503 en creación de cuenta Broker Alpaca; comprueba `alpaca_broker` / `account.create`, status categórico, traceId, sin cause ni canarios. |
| C3 local | `AlpacaOrdenesWireMockTest.falloHttpDeAlpacaOrdersEmiteEventoConProveedorYOperacionSinCuerpoNiCredenciales` | WireMock 503 de Alpaca Orders; comprueba `alpaca_orders` / `orders.http`, status categórico, traceId y ausencia de cuerpo/credenciales. |
| C3 local | `AdaptadorInternacionalDatosTest.erroresDeAlphaFinnhubYPolygonEmitenEventosAntesDelFallbackSinFiltrarCredenciales` | Alpha Vantage 503, Finnhub con respuesta inválida y Polygon 503 durante failover; comprueba evento por proveedor/operación y ausencia de canarios. |
| C3 local | `StripePasarelaAdapterTest` (test de fallo/canarios) | Fallo de Stripe recargas simulado por WireMock; comprueba provider y redacción. |
| C3 local | `StripeSuscripcionesAdapterTest.falloHttpDeStripeSuscripcionesEmiteEventoSinMensajeNiCausaExterna` | Stripe suscripciones 500 con mensaje canario; comprueba `stripe_subscriptions` / `checkout.create`, traceId y ausencia de cause/secreto. |
| C3 local | `CanalCorreoSmtpAdapterTest.falloSmtpEmiteEventoCategorizadoSinTextoExternoNiCausa` | `MailSendException` sintética; comprueba `smtp` / `email.send`, outcome, traceId y ausencia de texto/cause. SMTP no usa protocolo HTTP ni WireMock. |
| C3 modos adicionales | Suites de cada adaptador indicadas arriba | Sólo quedan demostrados los escenarios descritos por cada test; 4xx, timeout, interrupción, error de conexión y respuesta malformada no se deben inferir si no están expresamente cubiertos por un test. La suite WireMock debe ejecutarse con sockets habilitados. | No se declara cobertura universal de todos los modos de fallo por frontera a partir de una única prueba 5xx. |
| C3 externo | `CollectorAcceptance-<environment>` (fuera del repo) | Evento sintético `provider.request.failed` emitido en ambiente de prueba usando su collector configurado y SLA aprobado | Prueba ingestión, regla activa, notificación recibida y latencia dentro del SLA configurado. Requiere SLA y evidencia adjunta para marcar C3 PASS. |
| C4 | `CuotaExhaustionEventIntegrationTest` | Token bucket/clock controlados, para limitadores de Alpaca, Alpha Vantage, Finnhub y Polygon | Segundo consumo rechazado; evento estructurado con `provider.quota.exhausted`, ambiente, operation y traceId; no se envía HTTP. El marcador legacy no reemplaza `event`. |
| C4 externo | `CollectorAcceptance-<environment>` (fuera del repo) | Evento sintético `provider.quota.exhausted` en ambiente de prueba | Regla del collector genera notificación y conserva traceId. Requiere evidencia adjunta para marcar C4 PASS. |
| C5 | `SecretRedactionIntegrationTest` (WireMock + appender + MockMvc) | Canarios únicos en Alpha/Finnhub/Polygon URL query, Authorization header, claves Alpaca, Stripe body/error.message, SMTP error, excepción de broker y respuesta HTTP genérica | Ningún canario en JSON completo, logger message, MDC, stack/cause de errores provider ni respuesta HTTP; `GlobalExceptionHandler` no registra `Throwable` provider. |
| C6 local | `ObservabilityProfileConfigurationTest.encoderSerializaUnEventoJSONUnicoConEnvironmentPorPerfil` | Configura `LogstashEncoder` para dev/staging/prod/test, serializa un evento Logback real por ambiente y parsea con Jackson `STRICT_DUPLICATE_DETECTION` | JSON parseable sin claves duplicadas; timestamp, application, environment, traceId, event y logger presentes; no `@timestamp`; la prueba de configuración existente verifica sólo console appender y ausencia de archivo. |
| C6 externo | `CollectorAcceptance-<environment>` (fuera del repo) | Instalar/usar configuración aprobada del ambiente; emitir log/evento sintético y ejecutar prueba de purga | Evidencia de destino, ingestión, filtros, alerta y purga según plazo configurado. No se ejecuta ni se marca PASS sin collector real/config. |

## Inventario revisado de proveedores y trabajos

- HTTP/providers: Alpaca Broker, Alpaca Market Data y Alpaca órdenes; Alpha Vantage, Finnhub,
  Polygon; Stripe recargas y Stripe suscripciones; SMTP. Canales SMS/WhatsApp son simulados en el
  repositorio actual; si se reemplazan por integración externa deben añadirse a la prueba parametrizada.
- Cuotas locales: Alpaca, Alpha Vantage, Finnhub y Polygon.
- Jobs `@Scheduled`: actualización cotizaciones US, internacional, evaluación de alertas, reconciliación
  Alpaca, reintento de altas y reintento de notificaciones.
- No hay `@Async` actualmente. Un salto asíncrono añadido luego debe probar propagación explícita de
  traceId; MDC no se copia implícitamente.

## Criterios externos y bloqueo

El test externo no existe como test de Maven porque el usuario decidió que el collector queda fuera del
repositorio y no hay destino/plazo configurado en esta rama. La evidencia de `CollectorAcceptance` es
necesaria para completar los criterios C3/C4/C6; una prueba local del evento JSON solo demuestra la
emisión del productor y no demuestra alarma, destino ni retención.
