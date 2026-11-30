# SCRUM-43 — Criterios verificables

Criterios numerados derivados de los cuatro criterios de la issue y de las decisiones del ADR
[`SCRUM-43-alpaca-orders.md`](SCRUM-43-alpaca-orders.md). Cada uno tiene una condición observable y
su forma de verificación. La matriz de tests sugeridos está en
[`SCRUM-43-tests.md`](SCRUM-43-tests.md).

Origen: **[I1]** una orden efectiva como máximo una vez; **[I2]** sincronización de id/estado;
**[I3]** errores registrados sin secretos; **[I4]** WireMock cubre éxito, rechazo, timeout y
reintento; **[A]** decisión del ADR.

### C1 — Una orden efectiva ante reintentos [I1, A]

- **QUÉ:** para un mismo `client_order_id` existe una sola orden efectiva.
- **CUÁNDO:** se invoca dos o más veces el envío (llamadas duplicadas, timeouts o reintentos).
- **ENTONCES:** `SELECT count(*) FROM orden WHERE client_order_id = ?` es 1; hay un solo
  `broker_order_id` distinto en Alpaca/WireMock; el número de POST HTTP puede ser mayor que 1, pero
  todos llevan el mismo `client_order_id` y el mismo cuerpo.
- **Verificación:** consulta JDBC sobre PostgreSQL de prueba plus
  `wireMock.verify(n, postRequestedFor(...).withRequestBody(matchingJsonPath(...)))` y aserción de
  ids externos distintos igual a 1. `[C1-CRÍTICO]` **Ajuste:** con la configuración por defecto `n`
  es como máximo 1 POST por ciclo de envío; el número de GET de verificación es 1–3. Los tests con
  dos invocaciones concurrentes se rigen por C22.

### C2 — `client_order_id` determinista [A]

- **QUÉ:** `client_order_id` es el UUID de la orden (`orden.id.toString()`), sin aleatoriedad por
  intento.
- **CUÁNDO:** se envía la orden, se reintenta, se reinicia el proceso y se reconcilia.
- **ENTONCES:** todas las solicitudes y la fila de BD contienen exactamente ese valor; no aparece un
  id nuevo entre intentos.
- **Verificación:** aserción sobre la solicitud capturada por WireMock y sobre
  `orden.client_order_id` en dos llamadas separadas; revisión estática de que el adaptador no genera
  un UUID propio.

### C3 — Unicidad en base de datos [A]

- **QUÉ:** existe la constraint `uq_orden_client_order_id` propuesta en V16.
- **CUÁNDO:** se intenta persistir una segunda orden con el mismo `client_order_id`.
- **ENTONCES:** la inserción falla con violación de unicidad y la transacción hace rollback.
- **Verificación:** `Flyway` aplica V16 en el contenedor PostgreSQL y un test de integración inserta
  dos filas idénticas esperando excepción; consulta a `information_schema.table_constraints`.

### C4 — Sincronización del identificador externo [I2, A]

- **QUÉ:** `orden.broker_order_id` contiene el `idExterno` devuelto por Alpaca.
- **CUÁNDO:** una respuesta 2xx (o una consulta de reconciliación) identifica la orden.
- **ENTONCES:** la columna es exactamente el id de la respuesta, no un valor inferido; si la
  respuesta no trae id, la columna sigue `NULL`.
- **Verificación:** lectura JDBC por `client_order_id` y comparación con el id del JSON stub de
  WireMock; caso adicional con id ausente.

### C5 — Sincronización del estado externo e interno [I2, A]

- **QUÉ:** `estado_externo` guarda el valor permitido de Alpaca (o `unknown`) y
  `estado_orden_id` el estado interno según la tabla de mapeo.
- **CUÁNDO:** llega una respuesta de envío/consulta con un estado conocido.
- **ENTONCES:** ambos valores son coherentes con la tabla, se inserta una fila en
  `orden_historial_estado` con el mismo `trace_id` y se actualiza `sincronizado_externo_en`.
- **Verificación:** test parametrizado con los 10 estados de Alpaca; consulta a las tres tablas
  (`orden`, `orden_historial_estado`, `auditoria_evento`) y aserción del evento
  `OrdenEstadoCambiado`.

### C6 — Persistir → enviar → guardar, con eventos tras el commit [A, SCRUM-33]

- **QUÉ:** T1 confirma la orden local, T2 confirma la aceptación del broker y los eventos se entregan
  solo después del commit.
- **CUÁNDO:** falla T1, falla T2 o falla el envío.
- **ENTONCES:** si falla T1 no hay ninguna petición HTTP ni auditoría; si falla T2 no se entrega el
  evento y el reconciliador completa la fila sin reenviar; si falla el envío no hay
  `broker_order_id`.
- **Verificación:** `TransaccionPort` falso que lanza excepción; contador de peticiones WireMock en
  cero; capturador de `PublicadorEventosPort` sin eventos antes del commit.

### C7 — Consulta antes de reenviar [A]

- **QUÉ:** toda repetición del POST está precedida por
  `GET /v2/orders:by_client_order_id?client_order_id=...`.
- **CUÁNDO:** el intento anterior terminó en timeout, 429 o 5xx.
- **ENTONCES:** `[C1-CRÍTICO]` el orden cronológico en WireMock es GET → (decisión) → POST **solo**
  si el flag `reenvio-incierto=true` y la ventana de observación expiró; por defecto GET → parar.
  Si la consulta falla (429/5xx/timeout) se lanza excepción, no hay POST y el estado es
  `EN_REVISION (8)` (`[C7-CRÍTICO]`).
- **Verificación:** inspección de `getServeEvents()` ordenados por tiempo y aserción de la secuencia
  de métodos y de la query param.

### C8 — Timeout con aceptación perdida [I1, I2, A]

- **QUÉ:** una orden aceptada cuya respuesta se perdió se recupera por consulta, sin crear otra.
- **CUÁNDO:** el POST hace timeout y el GET posterior devuelve la orden con `client_order_id`.
- **ENTONCES:** se adopta su `idExterno` y estado, se ejecuta T2 y no se realiza un segundo POST
  aceptado; la orden efectiva sigue siendo una. `[C6-CRÍTICO]` Si el estado ya era `filled`, una
  respuesta tardía del POST con `accepted` no degrada el estado y se audita
  `SINCRONIZACION_OMITIDA`.
- **Verificación:** stub con `Fault.NO_RESPONSE` o retardo superior al timeout, seguido de un GET
  200; conteo de órdenes distintas en WireMock y en BD igual a 1.

### C9 — Reintentos solo ante errores transitorios [A, I4]

- **QUÉ:** se reintenta solo 429, 5xx y fallos de red/timeout.
- **CUÁNDO:** Alpaca responde 400/401/403/404/409/422, devuelve `rejected`, o responde 429/503/timeout.
- **ENTONCES:** los primeros casos hacen exactamente 1 intento y terminan en rechazo/error de
  configuración; los segundos respetan el límite del criterio C10. `[C2-CRÍTICO]` 409/422 con código
  de `client_order_id` duplicado **no** cuenta como rechazo: dispara GET y adopción; solo el 422 de
  validación de payload marca `RECHAZADA (6)`.
- **Verificación:** test parametrizado de códigos de estado con aserción del número de peticiones
  capturadas.

### C10 — Backoff, límite y jitter [A]

- **QUÉ:** máximo 3 intentos de envío, esperas 500 ms y 1 s con jitter 0–30 %, `Retry-After`
  respetado con techo de 2 s.
- **CUÁNDO:** fallos transitorios consecutivos.
- **ENTONCES:** `[C1-CRÍTICO]` por defecto el número de POST es 1 y las esperas son de hasta 3 GET;
  con `reenvio-incierto=true` el número de POST está limitado por `maximo-intentos` (3 por defecto,
  configurable) **por orden** (`intentos_envio`,
  `[C8-MAYOR]`), la lista de esperas capturadas está dentro de los rangos y no se invoca
  `Thread.sleep` real en pruebas. `[C11-MAYOR]` un `Retry-After` con fecha HTTP superior al techo
  produce cero nuevos intentos en el ciclo.
- **Verificación:** dependencia de espera inyectable (`Espera`) que registra duraciones; aserción
  de límites numéricos.

### C11 — Reintentos agotados [A, I3]

- **QUÉ:** tras agotar los intentos se informa del fallo sin duplicar la orden.
- **CUÁNDO:** `[C1-CRÍTICO]` con `reenvio-incierto=true`, los 3 intentos fallan con errores
  transitorios y la consulta previa confirma 404; con el flag por defecto basta 1 intento y el
  resultado es `EN_REVISION (8)` (no `FALLIDA`).
- **ENTONCES:** se lanza `BrokerOrdenesNoDisponibleException` con código
  `PROVEEDOR_NO_DISPONIBLE`; la orden queda en `FALLIDA (9)` (o `EN_REVISION (8)` si hubo
  incertidumbre); hay auditoría `FALLIDO` con `trace_id`; la respuesta de API es genérica.
- **Verificación:** aserción de excepción, estado en BD, registro de auditoría y cuerpo de respuesta.

### C12 — Rechazo y errores de validación no se reintentan [I4, A]

- **QUÉ:** un rechazo de Alpaca (422 o estado `rejected`) es terminal.
- **CUÁNDO:** Alpaca responde 422 con un código de error de validación.
- **ENTONCES:** la orden queda `RECHAZADA (6)`, el motivo se guarda sanitizado y truncado a 300
  caracteres, se publica `OrdenEstadoCambiado` y no hay más POST.
- **Verificación:** stub 422, conteo de peticiones igual a 1, consulta a
  `orden_historial_estado.motivo` y al capturador de eventos.

### C13 — Estado desconocido sin inventar información [A]

- **QUÉ:** `unknown`, un estado no reconocido o un campo ausente no se traduce a un estado final.
- **CUÁNDO:** la respuesta/error no permite saber si la orden se ejecutó.
- **ENTONCES:** `estado_orden_id = EN_REVISION (8)`, `estado_externo = 'unknown'`,
  `broker_order_id` permanece `NULL` si no vino id, no se insertan filas en `orden_ejecucion` y no
  se publica `OrdenEjecutada`.
- **Verificación:** stub con JSON sin `status`/`id` o con `status: "unknown"`; aserción sobre BD,
  eventos y auditoría.

### C14 — Errores e indisponibilidad registrados [I3, A]

- **QUÉ:** cada error del proveedor y cada decisión de reintento deja rastro auditable.
- **CUÁNDO:** timeout, 429, 5xx, rechazo, error de consulta o agotamiento de reintentos.
- **ENTONCES:** existe un `RegistroAuditoria` con `ResultadoAuditoria.FALLIDO` o `RECHAZADO`,
  `traceId` no vacío y detalle con `ordenId`, `clientOrderId`, intento y código sanitizado; el log
  contiene la misma correlación.
- **Verificación:** `AuditoriaEnMemoriaAdapter` en unitarias o consulta a `auditoria_evento` en
  integración, más captura del appender de logs.

### C15 — Secretos nunca expuestos [I3, A]

- **QUÉ:** ni claves ni headers de autenticación aparecen en logs, auditoría, base de datos ni
  respuestas de API.
- **CUÁNDO:** se producen errores 401/403, timeouts, respuestas ilegibles o rechazos con mensaje del
  proveedor.
- **ENTONCES:** los placeholders `<ALPACA_API_KEY>` / `<ALPACA_API_SECRET>`, `Authorization`,
  `APCA-API-KEY-ID`, `APCA-API-SECRET-KEY` y el cuerpo crudo están ausentes de: appenders de log,
  `RegistroAuditoria.detalle`, columnas `orden` / `orden_historial_estado` / `auditoria_evento` y
  cuerpo de respuesta HTTP; el proveedor se reporta solo con `status`/`code` sanitizados.
- **Verificación:** aserciones `doesNotContain` sobre las cuatro superficies; revisión de que el
  adaptador parsea la respuesta en lista blanca antes de registrar.

### C16 — Cobertura WireMock de los cuatro escenarios de la issue [I4]

- **QUÉ:** están implementados y pasan tests WireMock de éxito, rechazo, timeout y reintento.
- **CUÁNDO:** se ejecuta la suite JUnit 5 (`wiremock-standalone` 3.9.1 ya disponible).
- **ENTONCES:** existen tests con esos nombres/escenarios y ninguno se omite; la matriz de
  [`SCRUM-43-tests.md`](SCRUM-43-tests.md) está completa (mínimo los ocho casos exigidos).
- **Verificación:** informe de Surefire/JUnit y revisión de la matriz criterion → test.

### C17 — Reemplazo del adaptador sin romper el contrato [A, SCRUM-33]

- **QUÉ:** `accionesud.integraciones.broker=alpaca` (`BROKER_ADAPTER`) registra el adaptador Alpaca
  para NYSE/NASDAQ; sin la propiedad sigue activo el simulado. SCRUM-44 configura LSE/TSE/ASX en
  `accionesud.integraciones.broker-internacional` (`BROKER_INTERNACIONAL`).
- **CUÁNDO:** se levanta el contexto con cada configuración.
- **ENTONCES:** el bean expuesto es `BrokerOrdenesPort` con las mismas firmas; los módulos que usan
  el simulado no cambian.
- **Verificación:** `ApplicationContextRunner` o arranque de contexto con ambas propiedades y
  aserción del tipo de bean.

### C18 — Ejecuciones registradas solo si son reales [I2, A]

- **QUÉ:** `orden_ejecucion` contiene únicamente fills informados por Alpaca.
- **CUÁNDO:** el estado es `partially_filled` o `filled` y la respuesta trae cantidad y precio.
- **ENTONCES:** cada fila tiene `id_ejecucion_externa` único, `cantidad_ejecutada > 0` y
  `precio_ejecucion > 0`; si falta precio no se inserta nada y se deja para reconciliación.
- **Verificación:** consulta a `orden_ejecucion` y aserción del evento `OrdenEjecutada` con
  `cantidadEjecutada` y `completa` coherentes con la respuesta. `[C4-CRÍTICO]` Ampliado por C21: el
  id del fill debe venir del endpoint `/fills`, no de un índice calculado.

## Criterios añadidos en la revisión adversarial (ronda 1)

Prefijos `[Cn-Sev.]` iguales a los del ADR. Cada criterio crítico tiene test en
[`SCRUM-43-tests.md`](SCRUM-43-tests.md).

### C19 — `client_order_id` duplicado se adopta, no se rechaza `[C2-CRÍTICO]`

- **QUÉ:** un 409/422 con código de duplicado de `client_order_id` es recuperable.
- **CUÁNDO:** un segundo envío (o un reenvío con flag activo) recibe ese código.
- **ENTONCES:** se emite `GET by_client_order_id`, se adopta `idExterno`/estado, no se cambia el
  `client_order_id`, no se marca `RECHAZADA (6)` y no se generan POST adicionales. Si el GET da 404:
  `EN_REVISION (8)`.
- **Verificación:** WireMock 422 con `code=client_order_id_exists` seguido de GET 200; aserción de
  `broker_order_id`, ausencia de evento de rechazo y conteo de POST.

### C20 — Un solo POST en vuelo por orden `[C3-CRÍTICO]`

- **QUÉ:** dos invocaciones concurrentes no producen dos POST simultáneos.
- **CUÁNDO:** dos hilos (o dos instancias con la misma BD) envían la misma orden.
- **ENTONCES:** `max concurrent POST` observado en WireMock = 1; ambas llamadas devuelven el mismo
  `broker_order_id`; hay una sola fila en `orden_ejecucion`/`transaccion`.
- **Verificación:** test con `CountDownLatch`, `Espera` inyectada que mantiene el primer POST abierto
  y `SingleFlightPort` (U) o `pg_advisory_lock` real (PG); aserción de adquisiciones y liberaciones.

### C21 — Fills con id real y `transaccion` única `[C4-CRÍTICO]`

- **QUÉ:** cada fill persistido corresponde a un `fill.id` de Alpaca y hay una sola `transaccion`
  por orden.
- **CUÁNDO:** estados `partially_filled` → `filled`.
- **ENTONCES:** `id_ejecucion_externa` es exactamente el id del JSON de `/fills`; `cantidad_ejecutada`
  y `precio_ejecucion` son los del fill; `SELECT count(*) FROM transaccion WHERE orden_id=?` = 1 con
  cantidad agregada y `simulada=false`; si `/fills` falla o un fill no trae id/precio, no se inserta
  nada y queda `EN_REVISION`.
- **Verificación:** WireMock con `GET /v2/orders/{id}/fills`; consultas JDBC a tres tablas y
  reintento del reconciliador.

### C22 — Evento de ejecución determinista `[C5-CRÍTICO]`

- **QUÉ:** el mismo fill nunca produce dos `OrdenEjecutada` con distinto `metadatos().id()`.
- **CUÁNDO:** se repite T2 tras reinicio del proceso o por el reconciliador.
- **ENTONCES:** el id del evento es
  `UUID.nameUUIDFromBytes(("alpaca-ejecucion:" + id_ejecucion_externa).getBytes(UTF_8))` en ambas
  publicaciones, y solo se publica cuando el INSERT de `orden_ejecucion` insertó una fila nueva.
- **Verificación:** capturador de eventos en dos invocaciones y aserción de igualdad de ids y de
  número de eventos = 1.

### C23 — No regresión de estados `[C6-CRÍTICO]`

- **QUÉ:** un estado final no puede ser sobrescrito por uno anterior.
- **CUÁNDO:** llega una respuesta tardía del POST o una consulta obsoleta después de `filled`.
- **ENTONCES:** `estado_orden_id` y `estado_externo` permanecen `EJECUTADA (11)` / `filled`, no se
  publica otro evento y existe auditoría `SINCRONIZACION_OMITIDA`.
- **Verificación:** WireMock POST lento 200 `accepted` + GET previo 200 `filled`; lectura JDBC.

### C24 — Fallo del GET nunca es «no existe» `[C7-CRÍTICO]`

- **QUÉ:** `Optional.empty()` solo significa 404 confirmado.
- **CUÁNDO:** `GET by_client_order_id` responde 429/5xx o hace timeout.
- **ENTONCES:** se lanza `BrokerOrdenesNoDisponibleException`, no hay POST y la orden queda
  `EN_REVISION (8)`.
- **Verificación:** WireMock `Fault.NO_RESPONSE` en el GET; aserción de excepción y de cero POST.

### C25 — Presupuesto persistido `[C8-MAYOR]`

- **QUÉ:** `intentos_envio` se graba antes del POST y sobrevive al reinicio.
- **CUÁNDO:** se detiene y reinicia el adaptador a mitad de los reintentos (con flag activo).
- **ENTONCES:** el total de POST en todos los procesos es ≤ `maximo-intentos` (3 por defecto) y la fila contiene `intentos_envio`,
  `ultimo_intento_en` coherentes.
- **Verificación:** dos instancias del adaptador sobre la misma BD de prueba; conteo WireMock.

### C26 — Traza del reconciliador `[C9-MAYOR]`

- **QUÉ:** el worker sin request HTTP produce un `trace_id` no vacío.
- **CUÁNDO:** `TrazabilidadPort.traceIdActual()` devuelve vacío.
- **ENTONCES:** se usa `reconcile-<client_order_id>` (≤64) en `orden_historial_estado`, auditoría y
  eventos.
- **Verificación:** capturador de MDC y consulta a las tres tablas; sin violación `NOT NULL`.

### C27 — Redacción completa de secretos `[C10-MAYOR]`

- **QUÉ:** se redacta el valor completo tras `api_key|secret|token|bearer|authorization`, y la URL
  configurada no contiene credenciales.
- **CUÁNDO:** mensaje tipo `api key abc123xyz invalid` o URL `https://usr:pwd@host`.
- **ENTONCES:** `abc123xyz`, `usr`, `pwd` y la URL completa no aparecen en log, auditoría, BD ni
  respuesta; el mensaje queda `[REDACTADO]`; el bean falla en arranque con mensaje genérico.
- **Verificación:** appender de log + `ApplicationContextRunner` con la URL malformada.

### C28 — `enviada_a_mercado_en` solo con aceptación `[C12-MAYOR]`

- **QUÉ:** no se marca envío a mercado para `new`/`unknown`/rechazos.
- **CUÁNDO:** GET o POST devuelve esos estados.
- **ENTONCES:** la columna permanece `NULL`; con `accepted` o posterior se escribe una sola vez.
- **Verificación:** test parametrizado de estados + lectura JDBC.

### C29 — Lista blanca de `estado_externo` en BD `[C13-MAYOR]`

- **QUÉ:** la columna solo admite los 10 valores documentados más `unknown`.
- **CUÁNDO:** se intenta persistir un estado nuevo del proveedor.
- **ENTONCES:** el adaptador degrada a `unknown` antes de T2; la constraint `ck_orden_estado_externo`
  rechaza cualquier otra inserción directa.
- **Verificación:** consulta a `pg_constraint` y test con `status="future_state_xyz"`.

### C30 — Id externo simulado no autoritativo `[C14-MAYOR]`

- **QUÉ:** un `broker_order_id='sim-*'` heredado se reemplaza por el id real sin violar `UNIQUE`.
- **CUÁNDO:** se adopta una orden previamente simulada.
- **ENTONCES:** la columna contiene el id real; si ya pertenece a otra fila, queda sin cambios,
  `EN_REVISION (8)` y auditoría `ID_EXTERNO_EN_CONFLICTO`.
- **Verificación:** inserción previa con `sim-*` y posterior adopción; test de conflicto.

### C31 — Contrato HTTP completo `[C15-MAYOR]`

- **QUÉ:** el cuerpo enviado es válido para Alpaca sin valores implícitos aleatorios.
- **CUÁNDO:** envío de cada `OrdenBroker.Tipo`.
- **ENTONCES:** `qty` entero, `side` en minúsculas, `type` mapeado, `time_in_force=day`, y
  `limit_price`/`stop_price` solo cuando corresponda; `client_order_id` y body byte-a-byte iguales
  entre intentos.
- **Verificación:** `withRequestBody(matchingJsonPath(...))` para los cuatro tipos y comparación de
  bodies entre POST 1 y POST 2.

### C32 — Existe el orquestador T1→T2 `[C16-MAYOR]`

- **QUÉ:** el flujo tiene un servicio de aplicación que persiste, envía y guarda; hoy no hay ningún
  llamador de `BrokerOrdenesPort.enviar` en `src/`.
- **CUÁNDO:** se ejecuta el caso de uso de envío de una orden de EE. UU.
- **ENTONCES:** T1 confirma antes de cualquier HTTP; T2 se ejecuta fuera de T1; si T1 falla, cero
  peticiones WireMock.
- **Verificación:** test `fallaPersistenciaAntesDelEnvioYNoHayLlamadaHttp` + revisión del bean.

### C33 — Cancelación sin reenvío ciego `[C17-MAYOR]`

- **QUÉ:** `cancelar` no reintenta y no marca cancelada ante incertidumbre.
- **CUÁNDO:** 204, 404, 401, 429/5xx/timeout.
- **ENTONCES:** 204/404 → GET y devolución del estado real (final devuelto tal cual); 401 → error de
  configuración; 429/5xx/timeout → excepción sin cambio de estado; cero POST de reenvío.
- **Verificación:** test parametrizado WireMock sobre `DELETE /v2/orders/{id}`.
