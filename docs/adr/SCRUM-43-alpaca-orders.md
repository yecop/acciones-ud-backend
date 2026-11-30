# ADR SCRUM-43 — Conexión del flujo de órdenes de EE. UU. con Alpaca sandbox

- **Estado:** propuesto (diseño técnico; este documento no implementa código ni modifica producción).
- **Dependencias:** SCRUM-33 (puertos, eventos y auditoría compartida) y SCRUM-34 (PostgreSQL y
  Flyway), ya mergeados en `main`.
- **Contrato:** se implementa `BrokerOrdenesPort` (`enviar`, `consultar`, `cancelar`) con el mismo
  significado que tiene hoy con `BrokerOrdenesSimuladoAdapter`. No se cambian las firmas ni
  `OrdenBroker.Solicitud` / `OrdenBroker.Respuesta`.

## Revisión adversarial — ronda 1 (decisiones correctivas)

Los prefijos `[Cn-...]` se usan en los tres documentos y en los nombres de los tests. **Toda decisión
CRÍTICA tiene decisión explícita y test asociado** en
[`SCRUM-43-tests.md`](SCRUM-43-tests.md); los criterios verificables añadidos están en
[`SCRUM-43-criterios.md`](SCRUM-43-criterios.md).

| ID | Sev. | Hallazgo (lo que el diseño daba por supuesto) | Decisión adoptada |
|---|---|---|---|
| `[C1-CRÍTICO]` | CRÍTICO | Se daba por garantizado que un POST duplicado con el mismo `client_order_id` devuelve la orden existente y que dos POST convergentes no crean dos órdenes. Eso es una propiedad **no verificada** del proveedor; Alpaca puede rechazar el duplicado con 422. | **Un POST por orden, por defecto.** Ante timeout/429/5xx solo se hacen GET acotados de verificación; nunca un segundo POST. El reenvío queda detrás del flag `reenvio-incierto=false` (por defecto) y solo con GET 404 tras una ventana de observación. Ver § *Política de timeout* y § *Reintentos*. |
| `[C2-CRÍTICO]` | CRÍTICO | Un 409/422 por `client_order_id` duplicado se trataba como «error de idempotencia, no reintentar» sin decir cómo se recupera `idExterno`; junto a la regla de 4xx terminal podría marcarse `RECHAZADA (6)` para siempre. | El código de error se clasifica: si es duplicado de `client_order_id`, se hace `GET by_client_order_id` y se **adopta** la orden; si no existe aún, se deja `EN_REVISION (8)` y sigue el reconciliador. Solo el 422 de **validación de payload** es rechazo terminal. |
| `[C3-CRÍTICO]` | CRÍTICO | Dos hilos/instancias pueden enviar la misma orden a la vez; la `UNIQUE` de BD llega tarde (después del HTTP) y no evita el doble POST. | **Single-flight** por `client_order_id` con `pg_advisory_lock(hashtextextended(client_order_id,0))` adquirido antes del POST y liberado en `finally` (seguro entre instancias), más contador `orden.intentos_envio` persistido. Ver § *Concurrencia*. |
| `[C4-CRÍTICO]` | CRÍTICO | Se decía «fills por `id_ejecucion_externa`» sin definir de dónde sale ese id; `filled_qty` es acumulado y no identifica fills. Además V14 crea `transaccion.orden_id UNIQUE` y el ADR no la menciona. | Los fills se leen de `GET /v2/orders/{id}/fills` con el `id` real de Alpaca; `filled_qty` solo dispara la consulta. `SCRUM-43` es propietario de `transaccion`/`comision` para fills reales (`referencia_externa = id_ejecucion_externa`, `simulada=false`), con agregación de parciales en una sola fila por orden. Ver § *Fills reales*. |
| `[C5-CRÍTICO]` | CRÍTICO | `MetadatosEvento.nuevo()` genera `UUID.randomUUID()`; reenviar desde el reconciliador tras un reinicio publicaría `OrdenEjecutada` con otro id y los consumidores (notificaciones SCRUM-51) no deduplicarían. | El `metadatos().id()` de `OrdenEjecutada` es **determinista**: `UUID.nameUUIDFromBytes(("alpaca-ejecucion:" + id_ejecucion_externa).getBytes(UTF_8))`; la publicación se hace solo si la fila de `orden_ejecucion` es nueva (INSERT ... ON CONFLICT DO NOTHING con conteo de filas). |
| `[C6-CRÍTICO]` | CRÍTICO | Una respuesta tardía del POST (`accepted`) podía sobrescribir un `filled` ya sincronizado por el reconciliador. | **Guarda de monotonía:** un estado final nunca se degrada; T2 compara y, si el estado entrante es anterior, no actualiza y audita `SINCRONIZACION_OMITIDA`. Ver § *Concurrencia*. |
| `[C7-CRÍTICO]` | CRÍTICO | `BrokerOrdenesPort.consultar` devuelve `Optional`; un GET con 429/5xx/timeout podía confundirse con «Alpaca no conoce la orden» y habilitar un reenvío. | Todo fallo del GET lanza `BrokerOrdenesNoDisponibleException`; `Optional.empty()` significa **solo** 404 confirmado. |
| `[C8-MAYOR]` | MAYOR | El presupuesto de reintentos vivía en memoria: un reinicio lo ponía a cero. | `orden.intentos_envio` y `ultimo_intento_en` en V16; el límite es por orden, no por invocación. |
| `[C9-MAYOR]` | MAYOR | El reconciliador no tiene request HTTP: `TrazabilidadPort` (MDC) puede estar vacío y `orden_historial_estado.trace_id` es `NOT NULL`. | traceId determinista `reconcile-<client_order_id>` (≤64) inyectado en MDC al iniciar el worker. |
| `[C10-MAYOR]` | MAYOR | La redacción `key|secret|token|...` solo tachaba la palabra, no el valor (`api key abc123` filtraba `abc123`); `ALPACA_BASE_URL` podía traer userinfo. | Redactar `clave:valor` completo y validar la URL (sin userinfo/query de credenciales) al arrancar. |
| `[C11-MAYOR]` | MAYOR | `Retry-After` puede ser una fecha HTTP; con techo de 2 s se aceleraría el envío contra el rate limit. | Si excede el techo, **no se reintenta en este ciclo**: `EN_REVISION` y lo recoge el reconciliador. |
| `[C12-MAYOR]` | MAYOR | `enviada_a_mercado_en` se escribía también para `new`/`unknown`. | Solo se escribe para estados que implican aceptación/enrutamiento. |
| `[C13-MAYOR]` | MAYOR | `estado_externo VARCHAR(32)` sin validación en BD: un valor futuro largo rompe T2. | `CHECK (estado_externo IS NULL OR estado_externo IN (...lista blanca...))` en V16; cualquier otro valor se graba `unknown`. |
| `[C14-MAYOR]` | MAYOR | Backfill V16 no gobierna `broker_order_id = 'sim-*'` heredado del simulado. | El id simulado no es autoritativo: se sobrescribe al adoptar, verificando `UNIQUE`; conflicto real → `EN_REVISION` + auditoría `ID_EXTERNO_EN_CONFLICTO`. |
| `[C15-MAYOR]` | MAYOR | No se define el cuerpo HTTP (mapping de `Tipo`, `time_in_force`, `qty` entero). | Ver § *Contrato HTTP*; `time_in_force=day` por defecto y cantidad entera. |
| `[C16-MAYOR]` | MAYOR | `enviar` no tiene hoy ningún llamador en el código (solo la declaración del puerto y el adaptador simulado). | Este issue incluye el servicio orquestador T1→T2; no se asume que exista. |
| `[C17-MAYOR]` | MAYOR | `cancelar` no define 404, reintentos ni estados `pending_cancel`/`stopped`. | Ver § *Cancelación*. |
| `[C18-MENOR]` | MENOR | El test de reenvío idempotente mockeaba siempre 200, ocultando el 422 real. | Se añade variante 422 → GET → adoptar. |

## Idempotencia

**La unidad de idempotencia es una ORDEN EFECTIVA, no un request HTTP.** Un mismo envío puede
generar varios POST por reintentos, pero todos representan la misma orden: mismo
`client_order_id`, mismo cuerpo, como máximo una orden creada en Alpaca, una fila en `orden` y un
`broker_order_id`. El criterio de la issue («una orden se envía como máximo una vez ante
reintentos») se verifica sobre la orden efectiva, no sobre el número de llamadas HTTP.

Regla de oro: el `client_order_id` se decide cuando nace la orden interna y nunca se regenera
durante un reintento, un cambio de hilo, un reinicio del proceso o una reconciliación.

Tres casos que deben distinguirse:

| Caso | Qué ocurre | Comportamiento exigido |
|---|---|---|
| **Request duplicado** `[C1-CRÍTICO]`, `[C2-CRÍTICO]` (misma orden, dos llamadas al caso de uso) | Llegan dos `OrdenBroker.Solicitud` con el mismo `idCliente` y el mismo payload. | **No se confía en que el POST duplicado devuelva la orden**: la segunda llamada hace primero `GET by_client_order_id`; si existe, se adopta `idExterno`/estado y termina sin POST. Si el GET da 404, el `single-flight` `[C3-CRÍTICO]` determina si ya hay un POST en vuelo: si lo hay, se espera y se reconsulta. Si Alpaca responde 409/422 con código de **duplicado de `client_order_id`**, se hace GET y se adopta; si el GET sigue 404 se deja `EN_REVISION (8)`. Solo el 422 de **validación de payload** es `RECHAZADA (6)`. Nunca se genera otro id. |
| **Timeout con aceptación en Alpaca** `[C1-CRÍTICO]` | El POST llegó y Alpaca creó la orden, pero la respuesta se perdió o venció el cliente. | Se hacen hasta 3 GET de verificación con backoff; si la orden aparece, se adopta y termina. **Por defecto no se reenvía el POST**: tras 404 confirmado se deja `EN_REVISION (8)` para el reconciliador. El reenvío con el mismo `client_order_id` solo se habilita con `reenvio-incierto=true` **y** tras una ventana de observación ≥ latencia máxima conocida de Alpaca; sigue siendo un único `client_order_id` y un único `broker_order_id`. |
| **Orden ya ejecutada** | El estado externo es `filled` (o cualquier otro estado final: `canceled`, `rejected`, `expired`). | No se reenvía, no se cancela y no se publica una segunda ejecución. `BrokerOrdenesPort.cancelar` devuelve la orden tal cual, como ya hace el adaptador simulado. Los fills se registran por `id_ejecucion_externa`, nunca por un id inventado. |

## `client_order_id` determinista + unique constraint

**Regla de derivación:** `client_order_id = orden.id.toString()`, el UUID canónico en minúsculas
generado al persistir la orden (36 caracteres, dentro del límite de 64 de Alpaca y con caracteres
permitidos). No se usa `UUID.randomUUID()` en el adaptador, ni un contador, ni la hora, ni un valor
por intento. En cada reintento se envía exactamente el mismo cuerpo JSON, incluido este campo.

**Migración propuesta `V16__alpaca_orden_client_order_id.sql`** (no incluida en este documento; se
ejecuta con el resto de migraciones de SCRUM-34):

```sql
ALTER TABLE orden
    ADD COLUMN client_order_id VARCHAR(64),
    ADD COLUMN estado_externo VARCHAR(32),
    ADD COLUMN sincronizado_externo_en TIMESTAMPTZ,
    ADD COLUMN intentos_envio SMALLINT NOT NULL DEFAULT 0,
    ADD COLUMN ultimo_intento_en TIMESTAMPTZ;

UPDATE orden SET client_order_id = id::text WHERE client_order_id IS NULL;

-- Sin SET NOT NULL: UNIQUE permite varias filas con NULL, así otros flujos (#20/#25/#26)
-- pueden crear órdenes sin client_order_id. El adaptador Alpaca lo llena al enviar.
ALTER TABLE orden ADD CONSTRAINT uq_orden_client_order_id UNIQUE (client_order_id);
CREATE INDEX idx_orden_estado_externo ON orden(estado_externo);

-- [C13-MAYOR] solo valores de la lista blanca; el adaptador degrada a 'unknown'
ALTER TABLE orden ADD CONSTRAINT ck_orden_estado_externo
    CHECK (estado_externo IS NULL OR estado_externo IN
    ('new','accepted','partially_filled','filled','canceled','rejected','expired',
     'pending_cancel','stopped','unknown'));
-- El límite superior lo fija la aplicación (maximo-intentos, configurable).
ALTER TABLE orden ADD CONSTRAINT ck_orden_intentos_envio
    CHECK (intentos_envio >= 0);
```

`intentos_envio`/`ultimo_intento_en` son la corrección `[C8-MAYOR]`: el presupuesto de reintentos
sobrevive a un reinicio del proceso. `[C14-MAYOR]`: el backfill **no toca** `broker_order_id`; los
valores `sim-*` heredados del adaptador simulado se consideran no autoritativos y se sobrescriben
con el id real al adoptar, comprobando antes la `UNIQUE` (si el id real ya pertenece a otra orden,
no se actualiza: `EN_REVISION (8)` + auditoría `ID_EXTERNO_EN_CONFLICTO`).

- `client_order_id` es la clave de idempotencia **ante Alpaca**; `UNIQUE` en base de datos es la
  última barrera contra un bug de aplicación que intente persistir dos órdenes con la misma clave.
- `broker_order_id VARCHAR(120) UNIQUE` ya existe desde V14: se reutiliza para el `idExterno` de la
  respuesta. No se crea otra columna para el identificador externo.
- `estado_externo` guarda solo un valor de la lista blanca de Alpaca (o `unknown`), nunca el cuerpo
  crudo de la respuesta. `sincronizado_externo_en` marca la última reconciliación exitosa.
- `orden_ejecucion.id_ejecucion_externa UNIQUE` (V4) sigue siendo la clave de cada fill real.

**Qué pasa con `clave_idempotencia` (V4):** se conserva. Su `UNIQUE (cuenta_id, clave_idempotencia)`
sirve para deduplicar la *solicitud de negocio/UI* dentro de una cuenta; no es la clave de Alpaca y
puede repetirse entre cuentas, por lo que no sirve como `client_order_id` global. El backfill de V16
se hace desde `id`, nunca desde `clave_idempotencia`. **Deuda documentada:** no se elimina ni se
renombra en este issue porque otros flujos aún la usan; su convivencia con `client_order_id` queda
registrada aquí para una futura limpieza.

## Flujo persistir → enviar → guardar → reconciliar

La atomicidad HTTP+BD no existe: se divide en transacciones cortas y se usa reconciliación para
cerrar la ventana. Ninguna transacción queda abierta mientras se llama a Alpaca.

1. **Persistir (T1, dentro de `TransaccionPort`).** Se inserta la orden con
   `estado_orden_id = PENDIENTE (1)`, `client_order_id = id::text`, `trace_id`, cuenta, acción,
   lado, cantidad y precios; se escribe la auditoría `ORDEN_CREADA` en la misma transacción y se
   publica `Eventos.OrdenCreada` (entrega `afterCommit`). **Se confirma:** la orden existe
   localmente y tiene una clave estable. No se hace ninguna llamada HTTP. Si T1 falla, hay rollback,
   no hay auditoría, no hay evento y no se envía nada.
2. **Enviar (fuera de T1).** `[C3-CRÍTICO]` Antes del POST se adquiere un **single-flight** por
   `client_order_id`: `pg_advisory_lock(hashtextextended(client_order_id, 0))`, liberado en
   `finally` (funciona entre instancias; en unitarias U se sustituye por un `SingleFlightPort` fake).
   Bajo el lock se incrementa `intentos_envio` en una transacción corta, se comprueba el límite y se
   llama a `POST /v2/orders` con `client_order_id` en el cuerpo y los headers de autenticación.
   **Se confirma:** nada más en BD; el resultado es una `OrdenBroker.Respuesta` o una excepción
   `BrokerOrdenesNoDisponibleException`.
3. **Guardar (T2, nueva transacción).** Con `idExterno` y estado conocidos se actualiza la misma
   fila por `client_order_id`: `broker_order_id`, `estado_orden_id`, `estado_externo`,
   `enviada_a_mercado_en` (solo si el estado lo implica, `[C12-MAYOR]`),
   `sincronizado_externo_en`; se inserta la fila correspondiente en `orden_historial_estado`
   (append-only), los fills **reales** en `orden_ejecucion` y `transaccion` (§ *Fills reales*), la
   auditoría `ORDEN_ENVIADA` / `ORDEN_ESTADO_SINCRONIZADO` y, tras el commit, `OrdenEstadoCambiado`
   y `OrdenEjecutada` cuando corresponda. `[C6-CRÍTICO]` T2 aplica la **guarda de monotonía**: si el
   estado actual es final y el entrante no lo es, no actualiza y registra
   `SINCRONIZACION_OMITIDA`. `[C5-CRÍTICO]` La publicación de `OrdenEjecutada` se condiciona a que el
   `INSERT ... ON CONFLICT (id_ejecucion_externa) DO NOTHING` haya insertado realmente una fila, y su
   `metadatos().id()` es determinista. **Se confirma:** la aceptación del broker quedó persistida y
   correlacionada con el `trace_id`.
4. **Reconciliar (worker).** Si T2 falla (BD caída, error de mapeo) o si el envío terminó en
   incertidumbre, la orden queda con `client_order_id` y sin `broker_order_id` (o con
   `estado_externo = 'unknown'`). El worker selecciona esas órdenes, inyecta el traceId
   `reconcile-<client_order_id>` `[C9-MAYOR]`, llama a
   `BrokerOrdenesPort.consultar(client_order_id)` y aplica T2 con el estado real. **Nunca reenvía
   ciegamente**: primero identifica si Alpaca ya conoce la orden. Los estados finales dejan de
   reconciliarse. Un fallo del GET propaga excepción (`[C7-CRÍTICO]`), nunca `Optional.empty()`.

Si el envío falla por validación/rechazo (4xx no transitorio), no hay T2 de aceptación: se registra
`RECHAZADA (6)` con motivo sanitizado, auditoría `RECHAZADO` y evento de cambio de estado; no se
reintenta. Si falla por indisponibilidad tras agotar reintentos, se registra `FALLIDA (9)` cuando se
sabe que no hubo aceptación, o `EN_REVISION (8)` si hubo timeout/incertidumbre.

## Política de timeout

Un timeout HTTP es un **resultado incierto**, no un fracaso confirmado. Alpaca pudo haber aceptado
la orden y solo perdimos la respuesta.

- **Ante cualquier resultado incierto del POST, solo consultar por `client_order_id`**
  (`GET /v2/orders:by_client_order_id?client_order_id=...`). `[C1-CRÍTICO]` La regla aplica también
  a 429 y 5xx: un 5xx puede haberse producido después de crear la orden. **La decisión por defecto
  es no reenviar el POST**, porque la idempotencia del POST ante Alpaca no está garantizada en el
  contrato de este issue (ver `Bloqueos` B1).
- **La consulta devuelve la orden (200):** se adopta `idExterno`, estado y `cantidadEjecutada`, se
  ejecuta T2 y se detienen los reintentos. Aunque luego llegue una respuesta tardía del POST, se
  ignora por la guarda de monotonía `[C6-CRÍTICO]`: ya existe un único registro efectivo.
- **La consulta devuelve 404:** `[C1-CRÍTICO]` se repite hasta 3 veces con backoff (consistencia
  eventual). Si sigue 404, la orden pasa a `EN_REVISION (8)` y el reconciliador sigue consultando.
  El reenvío del POST con el **mismo** `client_order_id` y el mismo cuerpo solo se permite si
  `accionesud.integraciones.broker.alpaca.reenvio-incierto=true` (por defecto `false`) **y** han
  pasado `observacion-incierto` (por defecto 5 min) desde el primer POST; aun así, el contador
  `intentos_envio < maximo-intentos` (3 por defecto, configurable) y el GET previo son obligatorios.
- **La consulta falla (429/5xx/timeout):** `[C7-CRÍTICO]` se lanza
  `BrokerOrdenesNoDisponibleException`; **nunca** se devuelve `Optional.empty()`, porque eso
  significaría «404 confirmado» y habilitaría un reenvío. Se deja la orden en `EN_REVISION (8)` con
  `estado_externo='unknown'`, se audita y el reconciliador lo intentará más tarde.
- **Aceptación perdida confirmada:** si un intento posterior o la consulta demuestra que la orden
  existe, ese es el único registro válido. Nunca se crea un segundo `client_order_id` para
  «arreglar» el timeout. Si el `idExterno` adoptado ya está asignado a otra fila,
  `[C14-MAYOR]` no se sobrescribe: `EN_REVISION` + `ID_EXTERNO_EN_CONFLICTO`.

## Reintentos

**Solo errores transitorios:** HTTP 429, HTTP 5xx (500, 502, 503, 504) y fallos de red/timeout
(conexión reiniciada, `Fault.NO_RESPONSE`, vencimiento del `HttpClient`).

**No se reintentan:** 400, 401, 403, 404, 405 y cualquier otro 4xx de validación o credenciales;
tampoco un estado devuelto por Alpaca de `rejected`, `expired` o `canceled`, ni una solicitud local
inválida (`OrdenBroker.Solicitud` ya valida sus campos). Un 401 indica configuración de
credenciales, no indisponibilidad transitoria. `[C2-CRÍTICO]` **Excepción:** 409/422 cuyo código
indique `client_order_id` duplicado **no** es rechazo de payload: se hace GET y se adoptan los datos
(§ *Política de timeout*). Solo el 422 de validación de payload es terminal.

- **Límite:** `[C1-CRÍTICO]`, `[C8-MAYOR]` máximo **1 POST por defecto**; con el flag de reenvío
  activo, máximo 3 POST por **orden** (1 inicial + 2 reintentos) contados en
  `orden.intentos_envio`, de modo que un reinicio no reinicia el presupuesto. Las consultas de
  verificación tienen su propio presupuesto de **3 GET por ciclo** y no cuentan como envíos.
- **Backoff:** espera exponencial 500 ms → 1 s. **Jitter** uniforme del 0–30 % sobre la espera para
  evitar sincronización entre instancias. Si Alpaca envía `Retry-After` en un 429, se respeta con
  techo de 2 s; si es una fecha HTTP y excede el techo, `[C11-MAYOR]` **no se reintenta en este
  ciclo** (`EN_REVISION`: el rate limit manda sobre la latencia). La espera se inyecta como
  dependencia para que las pruebas no duerman de verdad (mismo patrón que
  `StripePasarelaAdapter.Reintentos` / `Espera`).
- **Por intento se registra:** `ordenId`, `clientOrderId`, número de intento, marca de tiempo y
  duración, estado HTTP o tipo de fallo, código de error sanitizado, `traceId` y la decisión
  (`reenviar`, `adoptar`, `parar`). Nunca se registra el cuerpo, los headers ni las credenciales.
- **Agotados:** se lanza `BrokerOrdenesNoDisponibleException` (código
  `PROVEEDOR_NO_DISPONIBLE`) hacia el caso de uso, se escribe auditoría `FALLIDO` y la API responde
  un código genérico. El estado interno es `FALLIDA (9)` si se descartó aceptación, o
  `EN_REVISION (8)` si hubo incertidumbre; en este último caso el reconciliador sigue activo.

## Mapeo de estados externo → interno

El catálogo `estado_orden` tiene 10 estados base en V6 (`PENDIENTE`, `ENVIADA`,
`FIRMADA_POR_COMISIONISTA`, `EN_EJECUCION`, `CANCELADA`, `RECHAZADA`, `EXPIRADA`, `EN_REVISION`,
`FALLIDA`, `DETENIDA`) más `EJECUTADA (11)` añadido por V15 para SCRUM-32. La tabla cubre los 10
estados de Alpaca pedidos y todos los estados del catálogo, indicando cuáles no son producidos por
el broker.

| Estado Alpaca (`estado_externo`) | `OrdenBroker.Estado` | `estado_orden` interno | Regla |
|---|---|---|---|
| `new` `[C12-MAYOR]` | `ACEPTADA` | `PENDIENTE` (1) | Alpaca la recibió pero aún no la procesó. Se guarda `broker_order_id`; **no** se escribe `enviada_a_mercado_en`; no es final. |
| `accepted` | `ACEPTADA` | `ENVIADA` (2) | Aceptada, enrutamiento al mercado pendiente; sin ejecución. |
| `partially_filled` | `PARCIALMENTE_EJECUTADA` | `EN_EJECUCION` (4) | Usar `cantidadEjecutada` informada; solo fills con id real en `orden_ejecucion`. |
| `filled` | `EJECUTADA` | `EJECUTADA` (11, V15) | Terminal; `completa = true`; publicar `OrdenEjecutada` una sola vez. |
| `canceled` | `CANCELADA` | `CANCELADA` (5) | Terminal; no reenviar ni cancelar de nuevo. |
| `rejected` | `RECHAZADA` | `RECHAZADA` (6) | Terminal; `motivoRechazo` sanitizado en `orden_historial_estado.motivo`. |
| `expired` | `EXPIRADA` | `EXPIRADA` (7) | Terminal. |
| `pending_cancel` | `ACEPTADA` (aprox.) | `EN_EJECUCION` (4) | Cancelación solicitada pero la orden sigue viva; **no** marcar cancelada. |
| `stopped` | `CANCELADA` (aprox.) | `DETENIDA` (10) | Interpretación conservadora; `estado_externo` conserva el texto exacto. |
| `unknown`, ausente o no reconocido | `ACEPTADA` (aprox.) | `EN_REVISION` (8) | Sin ejecución asumida; no se publica `OrdenEjecutada`; se programa reconciliación. |

Estados del catálogo **no producidos por Alpaca**: `FIRMADA_POR_COMISIONISTA (3)` pertenece al
flujo de trading/comisionistas y no debe ser sobrescrito por el broker; `FALLIDA (9)` se usa solo
para fallo técnico tras agotar reintentos, nunca para un estado externo.

**Regla de no inventar información:** si la respuesta no trae `idExterno`, no se escribe
`broker_order_id`; si falta `cantidadEjecutada` o `precioPromedio`, no se asume cero para publicar
una ejecución ni se inserta un fill (la tabla exige `precio_ejecucion > 0`); si el estado no está en
la lista blanca se graba literalmente `unknown`; el `motivoRechazo` se recorta y sanitiza antes de
persistirlo. `estado_externo` nunca contiene un valor inventado para rellenar un hueco.

`[C12-MAYOR]` **`enviada_a_mercado_en`:** solo se escribe (una vez, `COALESCE` con el valor previo)
cuando `estado_externo ∈ {accepted, partially_filled, filled, pending_cancel, stopped, canceled}`.
Nunca para `new`, `rejected`, `expired`, `unknown` ni en una reconciliación que no haya confirmado
aceptación.

**Deuda de contrato (SCRUM-33):** el enum `OrdenBroker.Estado` solo tiene 6 valores y no
representa `pending_cancel`, `stopped` ni `unknown`. Se usan las aproximaciones indicadas en la
tabla sin cambiar la firma del puerto; la verdad completa viaja en `estado_externo` y en
`estado_orden_id`. Ampliar el enum sería un cambio de contrato fuera del alcance de este issue.

## Concurrencia, eventos y regresión de estados

- `[C3-CRÍTICO]` **Single-flight.** `pg_advisory_lock(hashtextextended(client_order_id, 0))` se
  adquiere antes de decidir si se llama al POST y se libera en un `finally`, aun si falla T1/T2. La
  `UNIQUE (client_order_id)` y `UNIQUE (broker_order_id)` son barreras de BD, **no** mecanismo de
  concurrencia: no sustituyen al lock. En las pruebas unitarias se inyecta `SingleFlightPort`.
- `[C8-MAYOR]` **Contador persistido.** `intentos_envio` se incrementa *antes* del POST dentro de una
  transacción corta; si el proceso muere, el contador ya quedó grabado. Un `intento` es un POST, no
  un GET. Si `intentos_envio >= maximo-intentos` (3 por defecto, configurable), no hay POST:
  `EN_REVISION (8)` y reconciliador.
- `[C6-CRÍTICO]` **Monotonía.** Orden de «fuerza» de estados: terminal (`filled`, `canceled`,
  `rejected`, `expired`, `stopped`) > `partially_filled` > `accepted` > `new` > `unknown`. T2 solo
  avanza; si el estado entrante es de menor fuerza que el persistido, se omite la actualización de
  `estado_orden_id`/`estado_externo` (se permite actualizar `sincronizado_externo_en`) y se escribe
  auditoría `SINCRONIZACION_OMITIDA` con ambos estados. Un `filled` nunca se degrada a `accepted`
  por una respuesta tardía del POST.
- `[C5-CRÍTICO]` **Idempotencia de eventos.** `OrdenEjecutada` se publica solo cuando el INSERT de
  `orden_ejecucion` insertó una fila nueva, y su `metadatos().id()` es
  `UUID.nameUUIDFromBytes(("alpaca-ejecucion:" + id_ejecucion_externa).getBytes(UTF_8))`, estable
  tras reinicios y reintentos. `MetadatosEvento.nuevo()` (que usa `UUID.randomUUID()`) **no** se usa
  para este evento. `OrdenEstadoCambiado` usa el mismo criterio con prefijo
  `alpaca-estado:` + `broker_order_id` + `estado_externo`. Los consumidores siguen aplicando su
  propio dedupe por `metadatos().id()` (`puertos-compartidos.md`).
- `[C9-MAYOR]` **Traza del worker.** Si `TrazabilidadPort.traceIdActual()` está vacío, el worker
  genera `reconcile-<client_order_id>` (≤64 caracteres, cumple `orden_historial_estado.trace_id`
  `NOT NULL`) y lo coloca en MDC antes de T2.

## Fills reales y transacciones (V14)

`[C4-CRÍTICO]` Alpaca expone `filled_qty` como **cantidad acumulada**, no como identificador de
fill. La secuencia obligatoria es:

1. Tras un estado `partially_filled` / `filled`, llamar a `GET /v2/orders/{broker_order_id}/fills`
   (misma autenticación, paginado con `until`/`limit` si hace falta).
2. Cada `fill.id` de Alpaca se inserta en `orden_ejecucion` con
   `id_ejecucion_externa = fill.id`, `cantidad_ejecutada` y `precio_ejecucion` del **fill**, nunca
   derivados de `filled_avg_price` global. `INSERT ... ON CONFLICT (id_ejecucion_externa) DO NOTHING`.
3. `filled_qty` (y `filled_avg_price`) solo se usan para decidir que hay fills que consultar y para
   el estado interno. Si el endpoint de fills falla o devuelve un fill sin `id`/precio > 0, **no se
   inserta nada**: orden en `EN_REVISION (8)` y el reconciliador lo reintenta. Nunca se sintetiza un
   `id_ejecucion_externa` a partir de un índice.
4. `[C4-CRÍTICO]` `SCRUM-43` es propietario de `transaccion` y `comision` para los fills reales: una
   sola fila por `orden_id` (`UNIQUE` en V14) con `referencia_externa = id_ejecucion_externa` del
   **último** fill, `cantidad_ejecutada = SUM` de los fills de esa orden, precio medio ponderado,
   `simulada = false`, y `comision` calculada por el flujo existente. El evento `OrdenEjecutada`
   se publica **después** de confirmar `transaccion`/`comision`, para que liquidación y notificaciones
   vean el mismo estado. Si el consumidor de SCRUM-32 ya crea `transaccion`, se desactiva esa ruta
   para órdenes con `broker_order_id` no nulo (ver `Bloqueos` B2).

## Contrato HTTP y cancelación

`[C15-MAYOR]` Cuerpo de `POST /v2/orders`: `symbol` (ticker), `qty` como **entero** (el puerto y
`orden.cantidad` son `INTEGER`; se rechaza cualquier fracción devuelta por Alpaca con
`EN_REVISION`, nunca se redondea), `side` (`buy`/`sell`), `type` (`market`/`limit`/`stop`/`take_profit`
según `OrdenBroker.Tipo`) y `time_in_force=day` por defecto; `limit_price`/`stop_price` solo para el
tipo correspondiente. La respuesta 2xx debe traer `id` y `client_order_id`; si el `client_order_id`
devuelto no coincide con el enviado, se descarta como `ID_EXTERNO_EN_CONFLICTO`.

`[C17-MAYOR]` **Cancelación.** `cancelar(idCliente)` no reintenta: `DELETE /v2/orders/{id}` (o el
verbo que use el adaptador). 204/200 → GET para confirmar y aplicar el estado; 404 → se considera
**ya cancelada o inexistente**, se hace GET y se devuelve el estado actual (equivalente al
comportamiento del adaptador simulado); 401/403/422 → excepción de configuración/validación sin
reenvío; 429/5xx/timeout → `BrokerOrdenesNoDisponibleException` sin marcar `CANCELADA`. Los estados
`pending_cancel` y `stopped` no se recancelan: se devuelve el estado según la tabla de mapeo y se
programa reconciliación.

## Redacción de secretos

- **Variables de entorno:** `ALPACA_API_KEY`, `ALPACA_API_SECRET` y `ALPACA_BASE_URL` para trading;
  `ALPACA_BROKER_API_KEY`, `ALPACA_BROKER_API_SECRET` y `ALPACA_BROKER_BASE_URL` para cuentas (ya
  presentes en `.env.example`). Se inyectan en propiedades tipo
  `accionesud.integraciones.broker.alpaca.*`. Ningún valor real se escribe en `application.yml`,
  en este ADR ni en los tests: solo los placeholders `<ALPACA_API_KEY>` / `<ALPACA_API_SECRET>`.
- **Solo en la solicitud HTTP:** los headers `APCA-API-KEY-ID` / `APCA-API-SECRET-KEY` (o Basic,
  según el adaptador de cuentas). No se registran ni se propagan al caso de uso.
- **Nunca se escribe en logs, auditoría, BD ni respuesta de API:** el valor de las claves,
  `Authorization`, headers completos, cuerpo crudo de request/response, tokens ni el mensaje de
  excepción del proveedor sin sanitizar. `client_order_id` y `traceId` **no** son secretos y sí se
  usan para correlacionar.
- **Sanitización de errores del proveedor:** `[C10-MAYOR]` se parsea el JSON de error y solo se
  conserva una lista blanca (`status`, `code`, `requestId` y, como mucho, un `message` recortado).
  La redacción **no** se limita a tachar la palabra clave: se sustituye el par completo por
  `[REDACTADO]` con un patrón equivalente a
  `(?i)\b(api[_-]?key|api[_-]?secret|secret|token|bearer|basic|authorization|password)\b\s*[:=]?\s*\S+`
  → `[REDACTADO]`, y después se aplica la comprobación final de que los valores marcador no aparecen.
  Las líneas `Authorization:` completas y los headers `APCA-*` se descartan siempre. Cualquier campo
  desconocido se descarta; si el cuerpo es ilegible se registra `'(detalle no disponible)'`. El
  detalle se limita a 300 caracteres para `orden_historial_estado.motivo` y a los campos pequeños de
  `RegistroAuditoria.detalle`.
- `[C10-MAYOR]` **Validación de configuración al arrancar:** `ALPACA_BASE_URL` /
  `ALPACA_BROKER_BASE_URL` deben ser HTTPS sin `userinfo` (`://usuario:clave@`) ni parámetros de
  query; si los tienen, el bean falla en el arranque con un mensaje genérico, sin imprimir la URL.
  Tamaño máximo del cuerpo de error leído: 8 KiB; el resto se descarta sin registrar.
- **Hacia el cliente:** `PROVEEDOR_NO_DISPONIBLE` o `ORDEN_RECHAZADA`, sin `e.getMessage()` crudo.
  Las pruebas afirman explícitamente que los placeholders de credenciales no aparecen en logs,
  auditoría en memoria/JDBC, columnas de `orden` ni cuerpo de respuesta.

## Qué se mockea de SCRUM-33/34

| Componente | Pruebas unitarias (fake de SCRUM-33) | Pruebas de integración (real de SCRUM-34) |
|---|---|---|
| `TransaccionPort` | `TransaccionLocalAdapter`: confirma commit/rollback y eventos `afterCommit` sin BD. | `TransaccionSpringAdapter` sobre `TransactionTemplate` y PostgreSQL real. |
| `RegistroAuditoriaPort` | `AuditoriaEnMemoriaAdapter`: consultable para aseverar acciones y `detalle`. | `AuditoriaJdbcAdapter` contra `auditoria_evento` (V12, append-only). |
| `PublicadorEventosPort` | Capturador en memoria de `EventoDominio` (o `PublicadorEventosTrasCommitAdapter` con listener de prueba) para verificar que no se entrega antes del commit. | `PublicadorEventosTrasCommitAdapter` real. |
| `RegistradorAuditoria` | Instancia **real**, con `TrazabilidadPort` falso y `Clock.fixed`; no se moquea la clase. | Instancia real con `TrazabilidadMdcAdapter` y `Clock.systemUTC()`. |
| `TrazabilidadPort` | Fake que devuelve un `traceId` fijo, comparable en auditoría/eventos/DB. | `TrazabilidadMdcAdapter` + `TraceIdFilter`. |
| Persistencia de órdenes | Repositorio en memoria con el mismo contrato (`insertar`, `buscarPorClientOrderId`, `actualizar`). | JDBC real sobre `orden`, `orden_historial_estado`, `orden_ejecucion` (V4, V14 y la V16 propuesta). |
| `BrokerOrdenesPort` | Lo implementa el **nuevo adaptador Alpaca**; el HTTP lo sirve WireMock. `BrokerOrdenesSimuladoAdapter` se reemplaza, no se usa en estos tests. | Igual: adaptador Alpaca real contra WireMock; no se llama a Alpaca sandbox de verdad. |
| Base de datos | No se usa. | `PostgresSpringSupport` (Testcontainers) de SCRUM-34 con Flyway V1–V15 + V16. |
| `SingleFlightPort` `[C3-CRÍTICO]` | Fake que cuenta adquisiciones/liberaciones y permite lanzar dos hilos. | `pg_advisory_lock` real sobre PostgreSQL de prueba. |
| `Espera` / `reenvio-incierto` `[C1-CRÍTICO]` | Falso que captura duraciones y fuerza el flag a `false`/`true` según el test. | Igual; el valor por defecto en producción es `false`. |
| `GET /v2/orders/{id}/fills` `[C4-CRÍTICO]` | WireMock devuelve fills con `id` real; repositorio en memoria aplica `ON CONFLICT DO NOTHING`. | JDBC real: `orden_ejecucion`, `transaccion` (`UNIQUE orden_id`) y `comision`. |

El broker simulado de SCRUM-33 se reemplaza únicamente por el adaptador Alpaca mediante
`accionesud.integraciones.broker=alpaca` (`BROKER_ADAPTER`, `@ConditionalOnProperty`), **sin cambiar
el contrato** `BrokerOrdenesPort`. Esta propiedad gobierna solo el lado EE. UU. (NYSE/NASDAQ);
SCRUM-44 usa la hermana `accionesud.integraciones.broker-internacional` (`BROKER_INTERNACIONAL`)
para LSE/TSE/ASX y enruta por mercado. El valor por defecto `simulado` (`matchIfMissing = true`) se
conserva para no romper los demás módulos. El bean Alpaca no es `@Primary`: cuando el router
internacional está activo, ese router es el punto único de entrada. Los eventos y la auditoría siguen las reglas de SCRUM-33: ocurren dentro
de la transacción de negocio y se entregan/consultan solo tras el commit.

## Bloqueos

| ID | Estado | Descripción | Impacto / salida |
|---|---|---|---|
| B1 | **RESUELTO** (por decisión conservadora; verificación empírica **ABIERTA**) | No está demostrado que Alpaca sandbox deduplique dos POST con el mismo `client_order_id` ni que devuelva la orden existente en lugar de 422. | No bloquea: por defecto **1 POST** y verificación solo por GET. Antes de activar `reenvio-incierto=true` hay que ejecutar el experimento controlado en sandbox (test de integración manual, no automatizado contra la nube) y documentar el código exacto de duplicado. Si el resultado contradice la suposición, se mantiene el flag en `false`. |
| B2 | **RESUELTO** | `transaccion.orden_id` es `UNIQUE` (V14) y no estaba claro si SCRUM-32 o SCRUM-43 crea la fila para fills reales. | Decisión: SCRUM-43 la crea (una por orden, agregando parciales) y desactiva la ruta simulada para órdenes con `broker_order_id` no nulo. Cubierto por tests `fillsReales...` y `transaccionUnica...`. |
| B3 | **RESUELTO** | No existe hoy un llamador de `BrokerOrdenesPort.enviar` en `src/` (solo la interfaz y el adaptador simulado). | Este issue incluye el servicio orquestador T1→T2; su ausencia no impide implementar porque está dentro del alcance. |
| B4 | **RESUELTO** | `OrdenBroker.Estado` no modela `unknown`/`pending_cancel`/`stopped`. | Se mantiene la aproximación de la tabla y la verdad en `estado_externo`; no requiere cambio de contrato ni decisión externa. |
| B5 | **ABIERTO** | Definir el valor exacto del código de error de Alpaca para «client_order_id duplicado» (para clasificarlo frente a 422 de validación). | No bloquea: mientras tanto se clasifica por `code` en una lista editable en configuración y, si no coincide, se aplica la regla segura (`EN_REVISION` + GET; nunca `RECHAZADA` definitiva). |
| B6 | **ABIERTO** | Confirmar latencia máxima de procesamiento de Alpaca sandbox para fijar `observacion-incierto` (por defecto 5 min). | No bloquea: el flag de reenvío está desactivado; el valor es configurable. |

**No hay ningún bloqueo que impida empezar la implementación con `reenvio-incierto=false`.**
Si se quiere habilitar el reenvío controlado antes de cerrar B1/B5/B6, eso sí requiere decisión humana:
marcar `ESCALAR` en ese momento.

## Changelog de la revisión adversarial (ronda 1)

- `[C1-CRÍTICO]` Timeout/429/5xx: de «reenvía y converge» a «solo GET; reenvío opcional tras flag y ventana». Tests: `timeoutCon404NoReenviaPorDefectoYQuedaEnRevision`, `reenvioHabilitadoTrasVentanaY404UsaMismoClientOrderId`.
- `[C2-CRÍTICO]` 409/422 duplicado: GET → adoptar, frente a rechazo terminal. Test: `clientOrderIdDuplicado422SeAdoptaPorGet...`.
- `[C3-CRÍTICO]` Single-flight con `pg_advisory_lock` + test de dos hilos.
- `[C4-CRÍTICO]` Fills desde `/fills` con id real y propiedad explícita de `transaccion`/`comision`.
- `[C5-CRÍTICO]` `metadatos().id()` determinista y publicación condicionada al INSERT real.
- `[C6-CRÍTICO]` Guarda de monotonía de estados; test de respuesta tardía `accepted` tras `filled`.
- `[C7-CRÍTICO]` Fallo del GET = excepción, nunca `Optional.empty()`.
- `[C8-MAYOR]` contador persistido `intentos_envio` para que el presupuesto no se reinicie al reiniciar el proceso.
- `[C9-MAYOR]` traceId del reconciliador. `[C10-MAYOR]` redacción de valor y validación de URL. `[C11-MAYOR]` `Retry-After` fecha. `[C12-MAYOR]` `enviada_a_mercado_en`. `[C13-MAYOR]` CHECK de estados. `[C14-MAYOR]` `sim-*`. `[C15-MAYOR]` contrato HTTP. `[C16-MAYOR]` orquestador. `[C17-MAYOR]` cancelación. `[C18-MENOR]` test 422.
