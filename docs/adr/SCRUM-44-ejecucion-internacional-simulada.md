# ADR SCRUM-44 — Ejecución simulada de órdenes internacionales (LSE, TSE, ASX)

- **Estado:** aceptado e implementado en la rama `feature/SCRUM-44-ejecucion-internacional-simulada`
  (el documento registró el diseño antes del código; la revisión adversarial se conserva abajo).
- **Dependencias:** SCRUM-33 (puertos, eventos y auditoría compartida), SCRUM-34 (PostgreSQL y
  Flyway), SCRUM-23/24 (estado y caché de cotizaciones) y SCRUM-32 (semillas de mercados), ya
  mergeados en `main`. No depende del código de SCRUM-43: la issue declara «Depende de: .» y ese
  cambio sigue aislado en su PR. Sí reutiliza las tablas compartidas `V4`/`V14`, por lo que el
  upsert fuerza `simulada=TRUE` para no mezclarse con transacciones reales tras el merge.
- **Contrato:** se implementa `BrokerOrdenesPort` (`enviar`, `consultar`, `cancelar`) sin cambiar sus
  firmas. El significado es el mismo contrato, no el mismo comportamiento por defecto: este
  adaptador devuelve `EJECUTADA` con un fill único; `ACEPTADA` solo se usa como control de prueba.
  No se cambian las firmas ni
  `OrdenBroker.Solicitud` / `OrdenBroker.Respuesta`. La información de ejecución que el contrato
  común no transporta (identificador de fill y hora) se expone por un puerto complementario
  `ProveedorEjecucionesSimuladasPort`, sin alterar el contrato compartido.

## Revisión adversarial — ronda 1 (decisiones correctivas)

Los prefijos `[Cn-...]` se usan en los tres documentos y en los nombres de los tests. **Toda decisión
CRÍTICA tiene decisión explícita y test asociado** en
[`SCRUM-44-tests.md`](SCRUM-44-tests.md); los criterios verificables añadidos están en
[`SCRUM-44-criterios.md`](SCRUM-44-criterios.md).

| ID | Sev. | Hallazgo (lo que el diseño daba por supuesto) | Decisión adoptada |
|---|---|---|---|
| `[C1-CRÍTICO]` | CRÍTICO | El mapa en memoria del broker simulado actual pierde la idempotencia al reiniciar el proceso: una reintención podría volver a ejecutar la orden. | **Persistencia antes que confianza.** El adaptador es idempotente por `idCliente` y, además, `orden_ejecucion.id_ejecucion_externa` es `UNIQUE`; el caso de uso consulta la transacción antes de llamar al broker. Ver § *Idempotencia*. |
| `[C2-CRÍTICO]` | CRÍTICO | `OrdenBroker.Solicitud` no trae `mercado`; suponer que el ticker basta permitiría ejecutar AAPL en LSE o un ticker internacional en NYSE. | **Resolución obligatoria por cotización.** El adaptador llama a `PrecioSimulacionPort`, exige `mercadoCodigo ∈ {LSE, TSE, ASX}` y rechaza cualquier otro mercado con `ValidacionException`. Ver § *Resolución de mercado*. |
| `[C3-CRÍTICO]` | CRÍTICO | `OrdenBroker.Respuesta` no transporta `id` ni `hora` de ejecución; «meterlo» en el DTO compartido rompería el contrato de SCRUM-33/43. | **Puerto complementario, DTO intacto.** `ProveedorEjecucionesSimuladasPort.obtener(idCliente)` devuelve `EjecucionSimulada` con ocho campos (orden, id externo del fill, mercado, cantidad, precio, hora, traceId y `mercadoAbierto`). Ver § *Registro de ejecución*. |
| `[C4-CRÍTICO]` | CRÍTICO | `transaccion.simulada` tiene `DEFAULT FALSE`; si el INSERT no lo fija, una ejecución simulada queda contabilizada como real. | **`simulada = TRUE` explícito en SQL** y aserción en la base. El repositorio nunca lee una transacción no simulada como resultado de SCRUM-44. Ver § *Transacción simulada*. |
| `[C5-CRÍTICO]` | CRÍTICO | Dos hilos con el mismo `idCliente` podrían publicar dos eventos `OrdenEjecutada` aunque la fila ejecutada sea una sola. | **Evento solo si el INSERT ganó.** `guardarEjecucion` devuelve `boolean`; el caso de uso publica y audita solo cuando insertó la fila. `computeIfAbsent` serializa el alta en el adaptador. Ver § *Concurrencia*. |
| `[C6-CRÍTICO]` | CRÍTICO | Una orden MARKET sin cotización en caché podría ejecutarse con precio inventado. | **Sin precio, sin ejecución.** Para MARKET se exige `PrecioSimulacion.precio() > 0`; para LIMIT/STOP se usa el precio explícito de la solicitud. Nunca se usa `BigDecimal.ZERO` como sustituto. Ver § *Precio*. |
| `[C7-CRÍTICO]` | CRÍTICO | Un identificador aleatorio por fill no es reproducible tras un reintento y podría colisionar entre órdenes. | **Identificador determinista:** `int-sim-<MERCADO>-<idCliente>-1`. SCRUM-44 produce un solo fill por orden; no hay secuencia persistida ni llenados múltiples. Ver § *Identificadores*. |
| `[C8-MAYOR]` | MAYOR | Una cancelación o rechazo posterior podría sobrescribir un estado final `EJECUTADA`. | **Estados finales no se degradan.** `fijarEstado` y `cancelar` respetan `Estado.esFinal()`. Esto difiere del broker simulado genérico, que sí permite sobrescribir; aquí se decide conservativamente. Ver § *Estados*. |
| `[C9-MAYOR]` | MAYOR | El traceId de la solicitud podría perderse entre adaptador, auditoría y base. | El caso de uso toma `TrazabilidadPort.traceIdActual()` y lo pasa a ejecución, transacción, auditoría y metadatos del evento. Ver § *Trazabilidad*. |
| `[C10-MAYOR]` | MAYOR | El mercado cerrado podría interpretarse como «no se puede simular» o, al revés, como ejecución real. | **La simulación es determinista y no depende del reloj de mercado**; se registra `mercadoAbierto` solo como detalle de auditoría. Nunca se afirma que se envió a un mercado real. Ver § *Simulación, no conexión*. |
| `[C11-MAYOR]` | MAYOR | Un bean `BrokerOrdenesPort` nuevo podría competir con el simulado por defecto y romper `CompartidoIntegrationTest`. | **Una propiedad por lado:** `accionesud.integraciones.broker-internacional=internacional-simulado` crea el delegado internacional y un router `@Primary`; `broker` sigue gobernando NYSE/NASDAQ y `simulado` es `matchIfMissing=true`. Ver § *Configuración*. |
| `[C12-MAYOR]` | MAYOR | Una partially-filled repetida podría sumar dos veces la misma cantidad. | Un solo fill determinista por orden con id fijo `-1`; `ON CONFLICT DO NOTHING` impide duplicarlo. `PARCIALMENTE_EJECUTADA` es un estado observable, no una fuente de fills adicionales. Ver § *Llenados parciales*. |
| `[C13-MAYOR]` | MAYOR | El endpoint de simulación actual es de solo lectura; añadir un POST de ejecución sin crear orden dejaría FK rotos. | **Fuera de alcance:** no se añade API REST. El caso de uso recibe un `ordenId` existente; la creación de órdenes pertenece a otro story. Ver § *Alcance*. |
| `[C14-MAYOR]` | MAYOR | El nombre de la migración podría chocar con la V16 de SCRUM-43 al fusionar ambas ramas. | **Versión no conflictiva:** `V17__ejecucion_internacional_simulada.sql`, sin depender de columnas añadidas por SCRUM-43. Ver § *Migración*. |
| `[C15-MENOR]` | MENOR | La comisión podría quedar inconsistente si se calcula con distinta clave por mercado. | SCRUM-44 no crea `comision`; la transacción queda disponible para el proceso de liquidación existente. Se documenta explícitamente. Ver § *Transacción simulada*. |
| `[C16-CRÍTICO]` | CRÍTICO | Si la orden ya tiene una transacción real (`simulada=false`), el `ON CONFLICT (orden_id)` podría convertirla en simulada al fusionar con SCRUM-43. | **Rechazo previo:** el caso de uso consulta cualquier transacción de la orden antes de llamar al broker y falla con `ValidacionException("orden", ...)`. El upsert también fuerza `simulada=TRUE`. Ver § *Transacción simulada*. |
| `[C17-MAYOR]` | MAYOR | `PrecioSimulacionAdapter` lanza `ProveedorNoDisponibleException` cuando no hay cotización; el diseño daba por supuesto un `precio()==null`. | Se traduce esa excepción a `BrokerOrdenesNoDisponibleException` en el adaptador. Los precios `<=0` de LIMIT/STOP se rechazan con `ValidacionException`. Ver § *Precio*. |
| `[C18-MAYOR]` | MAYOR | Registrar el adaptador como dos beans distintos crearía ambigüedad al inyectar los puertos y dejaría el proveedor sin el mapa del broker. | **Un único bean** implementa `BrokerOrdenesPort` y `ProveedorEjecucionesSimuladasPort`; las tres inyecciones (ambos puertos y el adaptador concreto) resuelven a la **misma instancia**; test CTX con `isSameAs`. Ver § *Configuración*. |
| `[C19-MAYOR]` | MAYOR | Un reintento podría cambiar el traceId de la transacción ya persistida y devolver un resultado distinto. | El upsert conserva el `trace_id` original; el resultado repetido se reconstruye desde la fila (incluido su traceId), derivando mercado e `idExterno` de `referencia_externa`. Ver § *Idempotencia*. |
| `[C20-MAYOR]` | MAYOR | «Mismo flujo que el broker simulado» podría interpretarse como `enviar → ACEPTADA` sin fill y confundir la ejecución inmediata de SCRUM-44. | `enviar` devuelve `EJECUTADA` con el fill; `ACEPTADA` solo se fija explícitamente en pruebas. El contrato es común, el comportamiento por defecto es propio de este adaptador. Ver § *Estados*. |
| `[C21-MENOR]` | MENOR | `CodigoMercado.desde("XYZ")` lanza `IllegalArgumentException`, no `ValidacionException` como promete el criterio. | Se captura y se traduce a `ValidacionException("mercado", ...)` antes de registrar la orden. Ver § *Resolución de mercado*. |

## Resolución de mercado

El adaptador no adivina mercados a partir del ticker. Llama a
`PrecioSimulacionPort.obtener(ticker, tipo == MARKET)` y usa `mercadoCodigo` como fuente
autoritativa, normalizado con `CodigoMercado.desde(...)`. Solo `LSE`, `TSE` y `ASX` son elegibles.
Un ticker de NYSE/NASDAQ o un mercado desconocido produce `ValidacionException("mercado", ...)`
antes de crear cualquier estado en el adaptador; `IllegalArgumentException` de `CodigoMercado.desde`
se traduce a esa misma excepción de dominio. El nombre del mercado se guarda en la auditoría.

## Precio

- `MARKET`: precio de la cotización en caché. Si `PrecioSimulacionAdapter` lanza
  `ProveedorNoDisponibleException` o el precio no es positivo, se traduce a
  `BrokerOrdenesNoDisponibleException`; nunca se inventa un precio.
- `LIMIT`: `precioLimite` de la solicitud (simulación de ejecución al límite).
- `STOP_LOSS` / `TAKE_PROFIT`: `precioStop` de la solicitud.

Un precio explícito `<= 0` se rechaza con `ValidacionException` antes de llamar al broker. El precio
se normaliza a `scale=4` con `HALF_UP`, igual que el tipo `NUMERIC(18,4)` de `orden_ejecucion`.

## Estados

El adaptador usa `OrdenBroker.Estado` sin traducciones nuevas:

| Situación | Estado devuelto | Cantidad ejecutada | Regla |
|---|---|---:|---|
| Envió y cotización válida | `EJECUTADA` | solicitada | `Respuesta` con `idExterno` determinista y `precioPromedio` del fill. |
| Se fija `PARCIALMENTE_EJECUTADA` | `PARCIALMENTE_EJECUTADA` | la fijada | No publica evento de orden completa. |
| Se fija `CANCELADA`, `RECHAZADA` o `EXPIRADA` | igual | la acumulada | Estado final; no se sobrescribe. |
| `consultar` de orden desconocida | — | — | `Optional.empty()`. |
| `cancelar` de orden desconocida | — | — | `IllegalArgumentException`, como el broker simulado actual. |

`fijarEstado` es un control de prueba explícito, documentado como tal; no simula un flujo de
mercado real.

## Identificadores

- `idExterno`: `ord-int-sim-<MERCADO>-<idCliente>`, estable para reenvíos.
- `idEjecucionExterna`: `int-sim-<MERCADO>-<idCliente>-1`. SCRUM-44 genera exactamente un fill por
  orden; no hay secuencia persistida ni múltiples fills.
- En un reintento sin el adaptador en memoria, el mercado y el `idExterno` se reconstruyen desde
  `referencia_externa`: `int-sim-LSE-<uuid>-1` ⇒ mercado `LSE` e `idExterno`
  `ord-int-sim-LSE-<uuid>`. Solo se consideran «idénticos» el estado, la cantidad, el precio, la
  hora, el id de ejecución y el traceId; el id del evento no se regenera porque no se publica otro.

## Idempotencia

| Caso | Comportamiento exigido |
|---|---|
| Primer `enviar` | Crea estado y devuelve `EJECUTADA` con fill único. |
| Segundo `enviar` con el mismo `idCliente` | Devuelve exactamente la misma `Respuesta`; no incrementa `envios()` ni crea otro fill. |
| Segundo caso de uso tras reinicio del adaptador | `buscarTransaccion` encuentra la transacción y devuelve sin llamar al broker. |
| Dos hilos concurrentes | `computeIfAbsent` + `INSERT ... ON CONFLICT DO NOTHING`; una sola fila y un solo evento. |
| Órdenes distintas | Distintos `idCliente` (UUID de orden) producen identificadores distintos y filas distintas; no se cambia el `idCliente` de una orden ya ejecutada. |
| Orden con transacción real previa | Se rechaza antes de llamar al broker con `ValidacionException("orden", ...)`; nunca se convierte en simulada. |

## Registro de ejecución

`ProveedorEjecucionesSimuladasPort` entrega `EjecucionSimulada(ordenId, idEjecucionExterna,
mercadoCodigo, cantidad, precio, ejecutadaEn, traceId, mercadoAbierto)`. El caso de uso la obtiene
después de `enviar` y la guarda con `EjecucionInternacionalRepositoryPort`. El reloj del adaptador
es inyectable: en pruebas es fijo, en producción `Clock.systemUTC()`.

## Concurrencia

No se introduce `SingleFlightPort` ni bloqueos de base adicionales. La combinación de
`ConcurrentHashMap.computeIfAbsent` y las restricciones `UNIQUE` existentes basta para el alcance:
el adaptador es el único productor de ejecuciones simuladas internacionales y el repositorio es la
barrera persistida. El evento se publica dentro de `TransaccionPort` solo si la inserción del fill
efectivamente insertó una fila.

## Transacción simulada

Se inserta/actualiza una `transaccion` por orden con `simulada = TRUE` tanto en el INSERT como en
el `DO UPDATE`, `referencia_externa` igual al `idEjecucionExterna` del fill único, cantidad y precio
del fill y `ejecutada_en` igual a su hora (no a la de sincronización). El `trace_id` original se
conserva en el conflicto. Antes de enviar se rechaza cualquier orden que ya tenga transacción (real o
simulada), de modo que nunca se convierte una transacción real en simulada. No se crea `comision`: ese
cálculo pertenece al flujo de liquidación, que debe excluir `simulada=TRUE`.

## Simulación, no conexión

No hay llamadas HTTP a LSE, TSE, ASX ni a proveedores de datos externos. Los precios vienen de la
caché ya existente (SCRUM-23/24). SCRUM-44 **no añade** credenciales: el adaptador no lee
`accionesud.auth.alpaca.*` ni ninguna otra API key/secret. Los mensajes y la auditoría usan la
palabra `SIMULADA` para evitar que se interprete como ejecución real.

## Configuración

```yaml
accionesud:
  integraciones:
    broker: ${BROKER_ADAPTER:simulado}                     # EE. UU.: simulado | alpaca (SCRUM-43)
    broker-internacional: ${BROKER_INTERNACIONAL:simulado} # LSE/TSE/ASX: simulado | internacional-simulado
```

`CompartidoBeansConfig` mantiene el broker `simulado` por defecto para NYSE/NASDAQ; SCRUM-43 activa
Alpaca con `broker=alpaca`. `OrdenesBeansConfig` registra el adaptador internacional solo cuando
`broker-internacional=internacional-simulado`, junto con un router `@Primary` que enruta por mercado
desde la caché de precios: NYSE/NASDAQ al broker de EE. UU. y LSE/TSE/ASX al simulador. Ese router
es el único bean público y se inyecta como `BrokerOrdenesPort` y como
`ProveedorEjecucionesSimuladasPort`, de modo que el fill consultado por el caso de uso es exactamente
el que produjo `enviar`. No se cambia el contrato ni se fuerza el nuevo adaptador en los perfiles
`test`, `staging` o `prod`.

## Migración

`V17__ejecucion_internacional_simulada.sql` solo crea índices para consultar ejecuciones por orden
y transacciones simuladas; no añade columnas, no toca `V16` de SCRUM-43 y no modifica semillas.
Las restricciones de unicidad que garantizan la idempotencia ya existen en `V4` y `V14`.

## Alcance

Incluye: adaptador, puerto complementario de ejecución, caso de uso, repositorio JDBC, migración,
configuración condicional y pruebas unitarias + PostgreSQL. Excluye: endpoint REST, creación o
reserva de órdenes, comisiones, reconciliación con proveedores reales y cambios en SCRUM-43.

## Bloqueos

| ID | Estado | Descripción | Impacto / salida |
|---|---|---|---|
| `B1` | **RESUELTO** | No existe flujo de creación de órdenes en `main`. | El caso de uso opera sobre un `ordenId` existente; la API pertenece a otro story. |
| `B2` | **RESUELTO** | `Respuesta` no transporta hora/id de fill. | Puerto complementario sin cambiar el contrato compartido. |
| `B3` | **RESUELTO** | Posible colisión de migración V16 con SCRUM-43. | Migración V17 independiente. |
| `B4` | **RESUELTO** | Docker no está disponible en local. | Las suites PostgreSQL se omiten en local y se validan en CI con guard. |

No hay bloqueo que impida empezar la implementación. Si aparece uno nuevo, se documenta aquí antes
de cambiar el código y se escala al responsable de la issue.

## Changelog de la revisión adversarial (ronda 1)

- `[C1-CRÍTICO]` De «el mapa en memoria basta» a «base + preconsulta + UNIQUE». Tests:
  `segundoEnvioNoCreaSegundaOrdenNiSegundoEvento`, `trasReinicioDelAdaptadorNoSeReejecuta`.
- `[C2-CRÍTICO]` De «el ticker identifica el mercado» a «`PrecioSimulacion.mercadoCodigo` con
  whitelist LSE/TSE/ASX». Tests: `mercadosInternacionalesResuelvenPrecioYEstado`,
  `tickerDeMercadoNoInternacionalSeRechazaSinEjecutar`.
- `[C3-CRÍTICO]` De «meter el fill en `Respuesta`» a «puerto complementario». Tests:
  `registroDeEjecucionTieneIdCantidadPrecioYHora`.
- `[C4-CRÍTICO]` De «INSERT por defecto» a «`simulada=TRUE` explícito y aserción en BD». Tests:
  `transaccionQuedaMarcadaComoSimuladaEnBase`.
- `[C5-CRÍTICO]` De «publicar siempre» a «publicar solo si INSERT insertó». Tests:
  `dosHilosConcurrentesSoloUnaEjecucionYUnEvento`.
- `[C6-CRÍTICO]` De «precio por defecto» a «sin cotización no se ejecuta». Tests:
  `mercadoSinCotizacionNoSeEjecuta`.
- `[C7-CRÍTICO]` De «UUID random por fill» a «id determinista `int-sim-<MERCADO>-<idCliente>-1` sin
  secuencia persistida». Tests: `identificadoresSonDeterministasTrasReinicio`.
- `[C8-C12]` Se añadieron reglas de estados finales, traceId, mercado cerrado, bean condicional y
  llenados parciales. Tests: `estadoFinalNoSeDegrada`, `traceIdSeConservaEnEjecucionYEvento`,
  `configuracionSeleccionaElAdaptadorInternacional`, `fillRepetidoNoSumaDosVeces`.
- `[C13-C15]` Se acotó el alcance (sin REST, V17 sin conflicto, sin comisión). Tests:
  `migracionV17CreaIndicesSinCambiarContrato`.

## Changelog de la revisión adversarial (ronda 2)

- `[C16-CRÍTICO]` Una transacción real previa se rechaza antes de llamar al broker y el upsert no
  la convierte en simulada. Tests: `transaccionRealPreviaSeRechazaSinLlamarAlBroker`,
  `transaccionRealPrevioNoSeDevuelveComoSimulada`.
- `[C18-MAYOR]` El adaptador se registra como un único bean para ambos puertos. Test:
  `configuracionUsaUnaSolaInstanciaDelAdaptador`.
- `[C19-MAYOR]` El reintento usa el `trace_id` persistido; el repositorio en memoria replica el
  `ON CONFLICT` JDBC. Tests: `reintentoConservaElTraceIdPersistido`, `fillRepetidoNoSumaDosVeces`.
- `[C17-MAYOR]` Cotización ausente y precio explícito no positivo fallan sin ejecutar. Tests:
  `proveedorSinCotizacionSeTraduceAErrorDeBroker`, `precioExplicitoNoPositivoSeRechaza`.
