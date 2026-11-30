# SCRUM-44 — Matriz criterio → test

Tests sugeridos (JUnit 5 + AssertJ). A diferencia de SCRUM-43 no hay endpoint HTTP que simular:
el adaptador obtiene precio y mercado por `PrecioSimulacionPort`, por lo que las pruebas unitarias
usan un fake determinista de ese puerto y un `Clock` fijo. La persistencia se valida con PostgreSQL
via Testcontainers, extendiendo `PostgresIntegrationSupport`. No se añade dependencia ni
`WireMockExtension`; no se hace ninguna llamada a LSE, TSE, ASX ni a proveedores reales.

Leyenda: **U** = test unitario sin Spring; **CTX** = contexto Spring con perfil `test`; **PG** =
PostgreSQL/Testcontainers (debe agregarse al guard de `.github/workflows/ci.yml`).

| Test sugerido (JUnit 5) | Criterio | Escenario | Entrada | Resultado esperado | Tipo |
|---|---|---|---|---|---|
| `mercadosInternacionalesResuelvenPrecioYEstado` | C2, C4, C5 | `PrecioSimulacionPort` devuelve LSE, TSE y ASX con cotización positiva | Ticker HSBA / 7203 / BHP, MARKET, cantidad 1 | `EJECUTADA`, `precioPromedio` positivo y `idExterno` con el mercado correcto | U |
| `tickerDeMercadoNoInternacionalSeRechazaSinEjecutar` | C4 | El puerto devuelve `NASDAQ` | AAPL, MARKET | `ValidacionException` con campo `mercado`; `ordenesRegistradas()==0` | U |
| `tickerConSufijoEnganosoNoSeEjecuta` | C19 | Ticker con sufijo `.L` pero `mercadoCodigo=NYSE` | `HSBA.L`, MARKET | Se rechaza por `mercadoCodigo`, no por el sufijo | U |
| `mercadoSinCotizacionNoSeEjecuta` | C6 | `precio()==null` con `cotizacionObligatoria=true` | HSBA, MARKET | `BrokerOrdenesNoDisponibleException`; sin estado ni fill | U |
| `tiposDeOrdenUsanSuPrecio` | C5 | MARKET/LIMIT/STOP_LOSS/TAKE_PROFIT | Precio de caché 175; límite 180; stop 170 | Precio ejecutado 175 / 180 / 170 / 170 | U |
| `consultaDevuelveElEstadoEnviado` | C3 | `enviar` y luego `consultar` con el mismo `idCliente` | Orden LSE | `Optional` con el mismo `idExterno`, estado y precio | U |
| `estadoFinalNoSeDegrada` | C23 | `fijarEstado(EJECUTADA)` y luego `cancelar` | Orden ASX | Sigue `EJECUTADA`; cantidad y precio sin cambios | U |
| `fijarEstadoNoDegradaEstadoFinal` | C2, C23 | `fijarEstado(RECHAZADA)` sobre una orden ya ejecutada | Orden TSE | Sigue `EJECUTADA` con la misma cantidad y precio | U |
| `mercadoCerradoSimulaYAuditaElEstado` | C24 | `mercadoAbierto=false` | Orden LSE | Se ejecuta igual; detalle de auditoría contiene `mercadoAbierto=false` | U |
| `mercadoCerradoSimulaYRegistraElEstado` | C24 | `mercadoAbierto=false` | Orden LSE | `EJECUTADA` y el fill conserva `mercadoAbierto=false` | U |
| `identificadoresSonDeterministasTrasReinicio` | C9, C22 | Se construye un segundo adaptador con el mismo reloj y `idCliente` | Misma solicitud dos veces en adaptadores distintos | `idExterno` e `idEjecucionExterna` idénticos; `ejecutadaEn` idéntico | U |
| `segundoEnvioNoCreaSegundaOrdenNiSegundoEvento` | C10, C11 | Dos `enviar` y dos casos de uso sobre el mismo id | Misma solicitud LSE | `envios()==1`, una fila, una transacción, un evento | U |
| `dosHilosConcurrentesSoloUnaEjecucionYUnEvento` | C5, C21 | Dos hilos con `CountDownLatch`, sin `Thread.sleep` en la aserción | Misma solicitud ASX | Una fila, una transacción, un evento; cero fallos | U |
| `dosHilosConcurrentesSoloUnaEjecucion` | C11 | Dos hilos con `CountDownLatch` contra el adaptador | Misma solicitud ASX | `envios()==1` y `ordenesRegistradas()==1` | U |
| `cancelacionDeOrdenDesconocidaFallaSinEstado` | C3 | `cancelar` antes de `enviar` | `idCliente` nuevo | `IllegalArgumentException`; mapa sigue vacío | U |
| `registroDeEjecucionTieneIdCantidadPrecioYHora` | C7, C8, C9 | Reloj fijo `2026-11-29T10:15:30Z` | Orden TSE, cantidad 3, precio 2800 | Fill con id `int-sim-TSE-...-1`, cantidad 3, precio 2800.0000, hora fija | U |
| `respuestaDelBrokerMantieneSuContrato` | C20 | Se compila contra `OrdenBroker.Respuesta` | Respuesta del adaptador | Seis componentes sin cambios; no hay nuevo campo en el DTO | U |
| `transaccionRealPrevioNoSeDevuelveComoSimulada` | C15 | Base con una transacción `simulada=false` | Misma orden | `existeTransaccion()==true` y `buscarTransaccion()` vacío | PG |
| `trasReinicioDelAdaptadorNoSeReejecuta` | C12 | Se ejecuta, se sustituye el adaptador por uno nuevo y se repite el caso de uso | Mismo `ordenId` | No hay segunda llamada al broker; resultado idéntico | U |
| `rechazoDelBrokerNoPersisteEjecucionNiEvento` | C2, C21 | Broker devuelve `RECHAZADA` | Orden LSE | Sin fill, sin transacción, sin evento; se informa el motivo | U |
| `fillRepetidoNoSumaDosVeces` | C26 | Se guarda dos veces el mismo `EjecucionSimulada` | `idEjecucionExterna` repetido | `numeroEjecuciones()==1`; precio agregado no se duplica | U + PG |
| `traceIdSeConservaEnEjecucionYEvento` | C16 | Caso de uso con `TrazabilidadPort` fijo | trace `0f1e2d3c-...` | Fill, transacción, auditoría y evento comparten traceId | U |
| `configuracionSeleccionaElAdaptadorInternacional` | C1, C25 | `@SpringBootTest(properties="accionesud.integraciones.broker-internacional=internacional-simulado")` | Perfil `test` | `BrokerOrdenesPort` es el router `@Primary`, con delegados EE. UU. e internacional | CTX |
| `nyseYNasdaqVanAlBrokerDeEstadosUnidos` / `lseTseYAsxVanAlSimuladorInternacional` | C1, C25 | `PrecioSimulacionPort` falso por ticker | Mercados NYSE, NASDAQ, LSE, TSE, ASX | Cada orden llega solo a su delegado; los `consultar`/`cancelar` y el fill conservan el delegado elegido | U |
| `configuracionMantieneElBrokerSimuladoPorDefecto` | C18 | Contexto sin propiedad `broker` | Perfil `test` | `BrokerOrdenesPort` sigue siendo `BrokerOrdenesSimuladoAdapter` | CTX |
| `migracionV17CreaIndicesSinCambiarContrato` | C13, C27 | Flyway aplica V17 sobre la base de prueba | Migraciones `classpath:db/migration` | Índices creados; inserciones repetidas colisionan; contrato V14 intacto | PG |
| `transaccionQuedaMarcadaComoSimuladaEnBase` | C14 | `EjecucionInternacionalJdbcAdapter` guarda fill y transacción | Orden seed LSE | `SELECT simulada FROM transaccion ...` devuelve `true`; `referencia_externa` es el id del fill | PG |

| `enviarDevuelveEjecutadaConFillUnico` | C29 | Envío con cotización válida LSE | HSBA, MARKET, cantidad 1 | `EJECUTADA`, cantidad 1, precio positivo, fill expuesto | U |
| `mercadoDesconocidoSeRechazaConValidacionException` | C30 | `mercadoCodigo="XYZ"` | Solicitud TSE | `ValidacionException("mercado", ...)`; sin orden registrada | U |
| `transaccionRealPreviaSeRechazaSinLlamarAlBroker` | C31 | Repositorio con transacción `simulada=false` | Misma orden | `ValidacionException("orden", ...)`; broker.sinLlamadas()==0 | U |
| `proveedorSinCotizacionSeTraduceAErrorDeBroker` | C32 | Fake lanza `ProveedorNoDisponibleException` | HSBA, MARKET | `BrokerOrdenesNoDisponibleException`; sin fill | U |
| `brokerCaidoRechazaSinRegistrar` | C17 | `simularCaida(true)` | HSBA, MARKET | `BrokerOrdenesNoDisponibleException`; sin estado ni fill | U |
| `precioExplicitoNoPositivoSeRechaza` | C33 | LIMIT con 0 y STOP con -1 | Misma orden | `ValidacionException` con campo correcto; broker.sinLlamadas()==0 | U |
| `configuracionUsaUnaSolaInstanciaDelAdaptador` | C34 | Contexto con `internacional-simulado` | Perfil `test` | `broker == ejecuciones == adaptador concreto` | CTX |
| `reintentoConservaElTraceIdPersistido` | C35 | Segundo caso de uso con trace distinto | Orden ya ejecutada | Resultado con trace original; una sola fila y un evento | U + PG |
| `configuracionNoAnadeCredenciales` | C36 | Revisión del diff | application.yml | Sin propiedades nuevas de api-key/secret | CTX |

## Notas de ejecución

- Los tests unitarios no usan `Thread.sleep`; la concurrencia se sincroniza con `CountDownLatch` y
  el retardo se coloca en el fake de `PrecioSimulacionPort` si hace falta.
- El reloj es `Clock.fixed` en unitarios. En PG se usa `Instant.parse("2026-11-29T10:15:30Z")`.
- Los ids son deterministas: no se usa `UUID.randomUUID()` para ejecuciones, solo para datos de
  prueba (orden, cuenta, usuario).
- La auditoría se captura con `AuditoriaEnMemoriaAdapter`; los eventos con una lista `CopyOnWriteArrayList`.
- La suite PG nueva extiende `PostgresIntegrationSupport`, repite `@Testcontainers(disabledWithoutDocker = true)`
  y se agrega a la lista `esperadas` de `.github/workflows/ci.yml`. El contenedor se comparte con
  otras suites, por lo que cada prueba elimina únicamente las filas que creó (`@AfterEach`); así
  no se alteran los recuentos globales de `MigracionesIntegrationTest`.
- No hay secretos: el adaptador solo consulta `PrecioSimulacionPort`. Las pruebas de contexto usan
  el perfil `test`, sin datasource ni proveedores externos.

## Changelog de la revisión adversarial (ronda 1)

- `[C1-CRÍTICO]` Se renombró `segundoEnvioNoDuplica` a
  `segundoEnvioNoCreaSegundaOrdenNiSegundoEvento` y se añadió `trasReinicioDelAdaptadorNoSeReejecuta`.
- `[C2-CRÍTICO]` Se añadieron `tickerDeMercadoNoInternacionalSeRechazaSinEjecutar` y
  `tickerConSufijoEnganosoNoSeEjecuta`.
- `[C3-CRÍTICO]` Se añadió `registroDeEjecucionTieneIdCantidadPrecioYHora` con puerto separado.
- `[C4-CRÍTICO]` Se añadió `transaccionQuedaMarcadaComoSimuladaEnBase`.
- `[C5-CRÍTICO]` Se añadió `dosHilosConcurrentesSoloUnaEjecucionYUnEvento`.
- `[C6-CRÍTICO]` Se añadió `mercadoSinCotizacionNoSeEjecuta`.
- `[C7-CRÍTICO]` Se añadió `identificadoresSonDeterministasTrasReinicio`.
- `[C8-C12]` Se añadieron `estadoFinalNoSeDegrada`, `mercadoCerradoSimulaYAuditaElEstado`,
  `configuracionSeleccionaElAdaptadorInternacional` y `fillRepetidoNoSumaDosVeces`.
- `[C13-C15]` Se añadieron `migracionV17CreaIndicesSinCambiarContrato` y
  `transaccionRealPrevioNoSeDevuelveComoSimulada`.
- `[Ronda 2]` Se corrigió el wiring a un único bean que implementa ambos puertos y se documentaron
  `configuracionUsaUnaSolaInstanciaDelAdaptador`, `transaccionRealPreviaSeRechazaSinLlamarAlBroker`
  y `reintentoConservaElTraceIdPersistido`.
