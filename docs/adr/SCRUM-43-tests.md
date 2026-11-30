# SCRUM-43 — Matriz criterio → test WireMock

Tests sugeridos (JUnit 5). Se usa `org.wiremock:wiremock-standalone:3.9.1`, ya presente en `pom.xml`
como dependencia de test, con `WireMockServer` de puerto dinámico, `@BeforeAll start`,
`@AfterAll stop` y `resetAll()` por test: el mismo estilo de `StripePasarelaAdapterTest` y
`RegistroIntegrationTest`. **No se introduce `WireMockExtension` ni nueva dependencia.** Ningún test
llama a Alpaca sandbox real; WireMock simula `ALPACA_BASE_URL`.

Rutas simuladas:

- `POST /v2/orders` — envío; cuerpo con `client_order_id`, `symbol`, `qty`, `side`, `type` y precios.
- `GET /v2/orders:by_client_order_id?client_order_id=<UUID>` — consulta previa a cualquier reenvío y
  reconciliación.
- `[C4-CRÍTICO]` `GET /v2/orders/{broker_order_id}/fills` — origen obligatorio de
  `id_ejecucion_externa`; el cuerpo incluye `id`, `qty` y `price` reales.
- `[C17-MAYOR]` `DELETE /v2/orders/{broker_order_id}` — cancelación (sin reenvío).
- Headers de petición verificados con valores marcador de los placeholders `<ALPACA_API_KEY>` y
  `<ALPACA_API_SECRET>` (nunca credenciales reales).
- `[C1-CRÍTICO]` Configuración bajo prueba: `reenvio-incierto=false` (por defecto) salvo en los tests
  que lo activan explícitamente; `observacion-incierto` inyectado como `Clock` falso. `Espera` y
  `SingleFlightPort` siempre inyectados (nunca `Thread.sleep`).

**Leyenda de fakes de SCRUM-33/34:**

- **U (unitario):** `TransaccionPort` = `TransaccionLocalAdapter` (SCRUM-33);
  `RegistroAuditoriaPort` = `AuditoriaEnMemoriaAdapter`; `PublicadorEventosPort` = capturador en
  memoria; `RegistradorAuditoria` real con `TrazabilidadPort` falso (traceId fijo) y `Clock.fixed`;
  repositorio de órdenes en memoria. El `BrokerOrdenesPort` es el adaptador Alpaca real contra
  WireMock. No se usa `BrokerOrdenesSimuladoAdapter`.
- **PG (integración):** PostgreSQL Testcontainers de SCRUM-34 (`PostgresSpringSupport`) con Flyway
  V1–V15 + V16; `TransaccionSpringAdapter`, `AuditoriaJdbcAdapter` (`auditoria_evento` V12),
  `PublicadorEventosTrasCommitAdapter` y repositorio JDBC real sobre `orden`,
  `orden_historial_estado`, `orden_ejecucion`, `transaccion` y `comision`. HTTP sigue siendo WireMock.
- `[C3-CRÍTICO]` `SingleFlightPort` = fake de U (con `CountDownLatch`) / `pg_advisory_lock` real de PG.

| Test sugerido (JUnit 5) | Criterio | Escenario WireMock (stub / status / retardo) | Entrada | Resultado esperado | Fakes 33/34 |
|---|---|---|---|---|---|
| `enviarOrdenConRespuestaCorrectaSincronizaIdYEstado` | C4, C5, C6, C16 | `POST /v2/orders` → 200 con `{"id":"ord-1","client_order_id":<uuid>,"status":"accepted","filled_qty":"0"}`; sin retardo. | Solicitud válida MARKET/COMPRA para una orden persistida en T1. | `broker_order_id = ord-1`, `estado_externo = accepted`, `estado_orden_id = ENVIADA`, `enviada_a_mercado_en` y `sincronizado_externo_en` no nulos; una fila de historial; auditoría `ORDEN_ENVIADA`; `OrdenEstadoCambiado` solo tras el commit; sin reintentos. | U; variante `PG` verifica commit real y tabla `auditoria_evento`. |
| `rechazo422NoSeReintentaYMarcaRechazada` | C9, C12, C14, C16 | `POST /v2/orders` → 422 con `{"code":"invalid_limit_price","message":"..."}`; sin retardo. | Orden LIMIT con precio rechazado por el broker. | Exactamente 1 POST; estado `RECHAZADA (6)`; `motivoRechazo` sanitizado en `orden_historial_estado.motivo`; auditoría `RECHAZADO` con traceId; evento de cambio de estado; no se lanza reintento. | U; capturador de eventos y auditoría en memoria. |
| `timeoutConAceptacionPerdidaSeReconciliaSinDuplicar` | C1, C7, C8, C16, C21, C22, C23 | `POST /v2/orders` con `withFixedDelay` mayor al timeout del cliente (o `Fault.NO_RESPONSE`); `GET ...by_client_order_id` → 200 con `id=ord-2`, `status=filled`, `filled_qty` completo; `GET /v2/orders/ord-2/fills` → 200 con `id=fill-2`. | Envío cuya respuesta se pierde aunque Alpaca creó la orden. | `[C1-CRÍTICO]` **cero POST adicionales** con `reenvio-incierto=false`; se adopta `ord-2`, estado `EJECUTADA (11)` y un fill con `id_ejecucion_externa=fill-2`; `count(distinct broker_order_id)=1`; `OrdenEjecutada` publicada una sola vez con id `nameUUIDFromBytes("alpaca-ejecucion:fill-2")`. | U; variante PG para `transaccion` única. |
| `[C1-CRÍTICO]` `timeoutCon404NoReenviaPorDefectoYQuedaEnRevision` | C1, C7, C8, C16 | Scenario WireMock: POST 1 → `Fault.NO_RESPONSE`; GET 1, 2 y 3 → 404; sin más stubs. | Timeout sin aceptación confirmada. | **Exactamente 1 POST**, 3 GET; estado `EN_REVISION (8)`; `estado_externo='unknown'`; ningún POST con reintento; auditoría con la decisión `parar` y `intentos_envio=1`. | U; `Espera` inyectable captura duraciones (sin `sleep` real). |
| `[C1-CRÍTICO]` `reenvioHabilitadoTrasVentanaY404UsaMismoClientOrderId` | C1, C7, C10, C25, C31 | POST 1 → `Fault.NO_RESPONSE`; 3 GET → 404; POST 2 → 200 `id=ord-3`. `reenvio-incierto=true` y `Clock` falso avanzado 5 min. | Reenvío controlado explícitamente habilitado (B1). | 2 POST, ambos con el **mismo** `client_order_id` y body byte-a-byte; `intentos_envio=2`; una sola orden efectiva; auditoría con `intento=2`. | U; el flag se activa únicamente en este test. |
| `[C1-CRÍTICO]` `reintentosAgotadosTerminanEnFallenSinDuplicarOrden` | C10, C11, C14, C16, C25 | Scenario con `reenvio-incierto=true`: tres POST → 503; antes de cada uno, GET → 404; backoff inyectado falso. | Indisponibilidad persistente de Alpaca. | `BrokerOrdenesNoDisponibleException` con código `PROVEEDOR_NO_DISPONIBLE`; exactamente 3 POST (1 + 2 reintentos) y `intentos_envio=3`; estado `FALLIDA (9)`; auditoría `FALLIDO`; respuesta de API genérica; cero órdenes efectivas. Con el flag por defecto: 1 POST y `EN_REVISION (8)`. | U; variante PG comprueba estado y `trace_id`. |
| `[C18-MENOR]` `reenvioIdempotenteNoCreaSegundaOrdenEfectiva` | C1, C2, C3, C16 | Variante A: primera llamada POST 200 `id=ord-4`, segunda llama directamente GET 200 `id=ord-4` (sin segundo POST). Variante B: segundo POST → 422 `code=client_order_id_exists`, GET → 200 `id=ord-4`. | Dos invocaciones del caso de uso con la misma orden. | 1 fila en `orden`, 1 `broker_order_id`, 1 fila de historial de envío; `client_order_id = orden.id.toString()` en todas las peticiones; en la variante B no se marca `RECHAZADA`. | U y `PG` (constraint `uq_orden_client_order_id` activa). |
| `[C4-CRÍTICO]` `consultaActualizaEstadoDePartiallyFilledAFilled` | C5, C18, C16, C21, C22 | POST inicial 200 `accepted`; GET → `partially_filled` + `GET /fills` → `[{id:fill-1,qty:2,price:190.10}]`; luego GET → `filled` + `GET /fills` → `[fill-1, {id:fill-2,qty:2,price:190.20}]`. | Worker de sincronización consulta dos veces la misma orden. | Estado `EN_EJECUCION (4)` → `EJECUTADA (11)`; 2 filas en `orden_ejecucion` con ids **reales**; `transaccion` única con cantidad 4 y precio medio ponderado; `OrdenEjecutada` con `completa=true` publicada una sola vez e id determinista. | `PG` preferido para verificar `UNIQUE(orden_id)` de `transaccion`. |
| `estadoDesconocidoNoInventaInformacionYQuedaEnRevision` | C13, C18 | GET → 200 con `status` ausente o `"unknown"` y sin `id`/`filled_qty`; sin retardo. | Respuesta ilegible/estado no reconocido del proveedor. | `estado_orden_id = EN_REVISION (8)`; `estado_externo = 'unknown'`; `broker_order_id` no se inventa; cero filas en `orden_ejecucion`; no se publica `OrdenEjecutada`; auditoría `FALLIDO` con detalle sanitizado y nueva reconciliación pendiente. | U; `PG` verifica que no se escribió un precio/cantidad falsos. |
| `erroresDelProveedorNoExponenSecretosEnLogsAuditoriaNiRespuesta` | C14, C15 | `POST /v2/orders` → 400/422 con cuerpo de error que incluye un valor marcador tipo `<ALPACA_API_SECRET>` y un `message` largo con `Bearer ...`; también caso de cuerpo ilegible. | Error del proveedor con datos sensibles en el cuerpo. | Se registran solo `status`, `code` y mensaje redactado/recortado (≤300); el valor marcador, `Authorization` y el cuerpo crudo no aparecen en appender de log, `RegistroAuditoria.detalle`, columnas de BD ni cuerpo de respuesta; la API devuelve `ORDEN_RECHAZADA` / `PROVEEDOR_NO_DISPONIBLE`. | U con appender de log capturado; `PG` cuando se audita en `auditoria_evento`. |
| `error401NoSeReintentaYNoRegistraCredenciales` | C9, C15 | `POST /v2/orders` → 401 con cuerpo genérico; sin retardo. | Credenciales mal configuradas en el entorno de prueba. | Exactamente 1 POST; excepción de proveedor sin el header ni la clave en el mensaje; auditoría `FALLIDO` indicando error de configuración, sin reintentos. | U; `TrazabilidadPort` falso para correlacionar el log. |
| `fallaPersistenciaAntesDelEnvioYNoHayLlamadaHttp` | C6 | Sin stubs: cualquier petición a WireMock debería fallar la prueba. | `TransaccionPort` falso lanza excepción en T1. | No hay POST ni GET; no hay auditoría ni evento; `orden` no existe; se propaga el error de persistencia. | U: `TransaccionLocalAdapter` sustituido por el que falla; `AuditoriaEnMemoriaAdapter` y capturador de eventos vacíos. |
| `fallaGuardadoTrasAceptacionYReconciliadorCompletaSinReenviar` | C6, C8, C4 | POST 1 → 200 con `id=ord-5`; GET posterior → 200 con el mismo `id` y `status=accepted`; sin retardo. | Fallo artificial de T2 justo después de la aceptación. | La orden queda temporalmente sin `broker_order_id`; el reconciliador completa T2 con `ord-5`; no hay segundo POST; auditoría de reconciliación con traceId. | `PG` con `TransaccionSpringAdapter` y repositorio JDBC real; inyección de fallo puntual en el guardado. |
| `clientOrderIdUnicoEnBaseDeDatosRechazaDuplicado` | C3 | Sin stubs (no hay HTTP). | Segunda inserción con el mismo `client_order_id`. | Violación de `uq_orden_client_order_id`; rollback de la transacción; la fila original permanece intacta. | `PG`: Flyway aplica V16; `TransaccionSpringAdapter` real. |
| `configuracionAlpacaRegistraElPuertoSinCambiarContrato` | C17 | Sin stubs (solo arranque de contexto). | Contexto con `accionesud.integraciones.broker=alpaca` y, por separado, sin la propiedad. | El bean `BrokerOrdenesPort` es el adaptador Alpaca en el primer caso y `BrokerOrdenesSimuladoAdapter` en el segundo; las firmas `enviar`/`consultar`/`cancelar` no cambian. | `ApplicationContextRunner`; no se usa BD ni el broker simulado como proveedor en el caso Alpaca. |
| `[C2-CRÍTICO]` `clientOrderIdDuplicado422SeAdoptaPorGet` | C19 | POST → 422 `{"code":"client_order_id_exists"}`; GET → 200 `id=ord-dup`. | Segundo envío de una orden ya creada. | Sin segundo POST; se adopta `ord-dup`; no hay `OrdenEstadoCambiado` a `RECHAZADA`; si el GET da 404 → `EN_REVISION (8)`. | U; auditoría en memoria con `clientOrderId`. |
| `[C2-CRÍTICO]` `error422DeValidacionSiEsTerminal` | C9, C12, C19 | POST → 422 `code=invalid_limit_price` con mensaje que incluye `<ALPACA_API_SECRET>`. | Rechazo real por payload. | 1 POST, `RECHAZADA (6)`, motivo sanitizado ≤300, cero GET de adopción. | U; Distinto del caso duplicado. |
| `[C3-CRÍTICO]` `dosHilosConcurrentesSoloUnPostEnVuelo` | C20 | POST bloqueado con `withFixedDelay` 300 ms; `Espera` y `SingleFlightPort` falsos. | Dos hilos envían la misma orden a la vez. | Concurrencia máxima de POST = 1; un solo `broker_order_id`; dos adquisiciones y dos liberaciones del lock; una sola fila en `transaccion`. | U con `CountDownLatch`; variante PG con `pg_advisory_lock`. |
| `[C4-CRÍTICO]` `fillsRealesConIdDeAlpacaNoInventado` | C21 | GET → `filled`; `GET /fills` → ids `fill-a`, `fill-b`; POST inicial 200. | Sincronización de fills. | `id_ejecucion_externa` exactamente `fill-a`/`fill-b`; cero filas con ids sintéticos; un evento con id derivado de `fill-b`. | PG. |
| `[C4-CRÍTICO]` `fallaEndpointFillsDejaEnRevisionSinFill` | C21 | GET → `filled`; `GET /fills` → 503. | Proveedor no entrega los ids de fill. | Cero filas en `orden_ejecucion` y `transaccion`; `EN_REVISION (8)`; reconciliador reintenta; no se calcula `qty` desde `filled_qty`. | U y PG. |
| `[C4-CRÍTICO]` `transaccionUnicaParaFillsParciales` | C21 | Dos rondas de `/fills` con el mismo `fill-a` repetido. | Reintento del worker con fills ya aplicados. | `INSERT ... ON CONFLICT DO NOTHING`: 2 filas en `orden_ejecucion`, **1** en `transaccion`, 1 evento. | PG. |
| `[C5-CRÍTICO]` `eventoEjecutadaIdDeterministaTrasReinicio` | C22 | Dos ciclos T2 con el mismo `fill-2`, el segundo tras crear una nueva instancia del adaptador. | Reinicio + reconciliación. | Un solo `OrdenEjecutada`; `metadatos().id()` igual en ambos intentos y distinto de `UUID.randomUUID()`. | U con capturador de eventos. |
| `[C6-CRÍTICO]` `respuestaTardiaNoDegradaFilled` | C23 | GET → 200 `status=filled`; POST original responde 200 `status=accepted` tardíamente. | Llegada fuera de orden. | BD sigue `EJECUTADA (11)`/`filled`; auditoría `SINCRONIZACION_OMITIDA`; cero `OrdenEstadoCambiado` adicionales. | U y PG. |
| `[C7-CRÍTICO]` `falloConsultaNuncaDevuelveOptionalEmpty` | C24 | GET → `Fault.NO_RESPONSE`; sin stubs de POST. | Indisponibilidad de la consulta. | `BrokerOrdenesNoDisponibleException`; cero POST; `EN_REVISION (8)`; `BrokerOrdenesPort.consultar` no devuelve `Optional.empty()`. | U. |
| `[C8-MAYOR]` `contadorIntentosPersistidoSobreviveReinicio` | C25 | flag `reenvio-incierto=true`; POST 503 en la instancia 1, nueva instancia sobre la misma BD, POST 503 en la instancia 2. | Reinicio a mitad de reintentos. | Total POST ≤3; `orden.intentos_envio=2` y `ultimo_intento_en` no nulo. | PG. |
| `[C9-MAYOR]` `reconciliadorSinRequestGeneraTraceId` | C26 | GET → 200 `accepted`; `TrazabilidadPort` devuelve `""`. | Worker sin MDC. | `trace_id='reconcile-<client_order_id>'` en `orden_historial_estado`, auditoría y evento; sin violación `NOT NULL`. | U y PG. |
| `[C10-MAYOR]` `redaccionEliminaValorTrasApiKey` | C27 | 422 con `message="api key abc123xyz invalid; Authorization: Bearer abc123xyz"`. | Error con secretos incrustados. | Ni `abc123xyz` ni `Authorization` aparecen en log/auditoría/BD/respuesta; queda `[REDACTADO]`. | U con appender capturado; variante PG. |
| `[C10-MAYOR]` `baseUrlConUserInfoFallaArranqueSinImprimirUrl` | C27 | Sin stubs. | `ALPACA_BASE_URL=https://usr:pwd@api.example.com`. | Bean falla con mensaje genérico; `usr`/`pwd`/URL ausentes en logs. | `ApplicationContextRunner`. |
| `[C11-MAYOR]` `retryAfterFechaFueraDelTechoNoReintenta` | C10 | 429 con `Retry-After: <fecha a 30 s>`; espera inyectada. | Rate limit con fecha HTTP. | Cero POST adicionales en el ciclo; `EN_REVISION (8)`; auditoría `RATE_LIMIT_DIFERIDO`. | U. |
| `[C12-MAYOR]` `estadoNewNoEscribeEnviadaAMercado` | C28 | POST 200 con `status=new`. | Orden aceptada pero no enrutada. | `enviada_a_mercado_en IS NULL`; `estado_orden_id=PENDIENTE (1)`; `broker_order_id` guardado. | U y PG. |
| `[C13-MAYOR]` `estadoFuturoSeDegradaAUnknownYConstraintLoRechaza` | C29 | GET → 200 `status="future_state_xyz"`. | Proveedor añade un estado. | `estado_externo='unknown'`, `EN_REVISION (8)`; inserción directa de `future_state_xyz` falla por `ck_orden_estado_externo`. | PG. |
| `[C14-MAYOR]` `idSimuladoSeSobrescribeYConflictoQuedaEnRevision` | C30 | Fila previa con `broker_order_id='sim-123'`; GET → 200 `id=ord-real`. Caso B: `ord-real` ya pertenece a otra orden. | Adopción sobre datos heredados del simulado. | Caso A: columna `ord-real`; caso B: sin cambios, `EN_REVISION`, auditoría `ID_EXTERNO_EN_CONFLICTO`. | PG. |
| `[C15-MAYOR]` `cuerpoHttpValidoParaLosCuatroTipos` | C31 | POST capturado para MARKET/LIMIT/STOP_LOSS/TAKE_PROFIT. | Envío de cada tipo. | `qty` entero, `side` minúsculas, `type` mapeado, `time_in_force=day`, precios solo cuando corresponda; body idéntico entre intentos. | U. |
| `[C16-MAYOR]` `orquestadorPersisteAntesDeLlamarAlBroker` | C32 | Sin stubs; `TransaccionPort` falso lanza en T1. | Fallo de persistencia. | Cero GET/POST; el servicio de aplicación existe y es el bean inyectado. | U. |
| `[C17-MAYOR]` `cancelacionSinReenvioCiego` | C33 | `DELETE /v2/orders/ord-1` → 204, 404, 401, 503 y `Fault.NO_RESPONSE` en casos separados; GET posterior según caso. | Cancelación en distintos resultados. | 204/404 → estado real devuelto y orden final intacta; 401 → error de configuración; 503/timeout → excepción sin marcar `CANCELADA`; nunca POST. | U. |

## Notas de ejecución

- Para forzar timeouts sin dormir, se combina `withFixedDelay` con un timeout de cliente corto
  inyectado, o `Fault.NO_RESPONSE` para fallos de conexión. El backoff se captura con la interfaz de
  espera inyectada, como en `StripePasarelaAdapter`.
- Los escenarios con varios estados usan `inScenario(...).whenScenarioStateIs(STARTED)` y
  `willSetStateTo(...)`, o stubs distintos por estado simulado; `resetAll()` en `@BeforeEach` evita
  fugas entre tests.
- Las aserciones de idempotencia se hacen siempre sobre la **orden efectiva** (filas en `orden` e ids
  externos distintos), no solo sobre el número de peticiones HTTP.
- La secuencia GET → POST se verifica con `getServeEvents()` ordenados por tiempo; es la prueba de
  que la política «consultar antes de reenviar» se cumple. `[C1-CRÍTICO]` Con el flag por defecto la
  secuencia esperada es POST → GET(×1..3) → parar; GET → POST solo en el test con
  `reenvio-incierto=true`.
- `[C3-CRÍTICO]` Los tests de concurrencia usan `getServeEvents()` y un contador atómico de POST en
  vuelo (incrementar antes del retardo, decrementar después); sin `Thread.sleep` real.
- `[C4-CRÍTICO]` Ningún test debe derivar `id_ejecucion_externa` de `broker_order_id`, de un índice
  ni de `filled_qty`: el id viene siempre del JSON de `/fills`.
- `[C5-CRÍTICO]` El capturador de eventos afirma igualdad de `metadatos().id()` entre reintentos;
  `UUID.randomUUID()` está prohibido para `OrdenEjecutada`.
- `[C10-MAYOR]` Los marcadores `<ALPACA_API_KEY>` / `<ALPACA_API_SECRET>` son literales de prueba;
  no se conecta nunca a Alpaca sandbox (B1 se verifica manualmente fuera de la suite).

## Changelog de la revisión adversarial (ronda 1)

- `[C1-CRÍTICO]` Renombrado `timeoutCon404ConfirmadoReintenta...` a
  `timeoutCon404NoReenviaPorDefectoYQuedaEnRevision`; nuevo test con flag activo.
- `[C2-CRÍTICO]` Nuevos tests de 422-duplicado (adoptar) frente a 422-validación (rechazar).
- `[C3-CRÍTICO]` Nuevo test de dos hilos con single-flight.
- `[C4-CRÍTICO]` Ruta `/fills` añadida; tres tests de fills reales, fallo del endpoint y
  `transaccion` única.
- `[C5-CRÍTICO]` Nuevo test de id de evento determinista tras reinicio.
- `[C6-CRÍTICO]` Nuevo test de respuesta tardía que no degrada `filled`.
- `[C7-CRÍTICO]` Nuevo test de fallo del GET sin `Optional.empty()`.
- `[C8-MAYOR]` a `[C17-MAYOR]`: tests de contador persistido, trace del worker, redacción,
  `Retry-After`, `enviada_a_mercado_en`, lista blanca, `sim-*`, contrato HTTP, orquestador y
  cancelación.
