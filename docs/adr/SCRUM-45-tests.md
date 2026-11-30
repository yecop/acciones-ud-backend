# SCRUM-45 — Matriz criterio → test

Tests JUnit 5 + AssertJ. Los unitarios usan `Clock.fixed`, un `TrazabilidadPort` fijo y fakes de
`ParametrosPort` y del repositorio; la persistencia real se valida con
PostgreSQL/Testcontainers extendiendo `PostgresIntegrationSupport`. No se usan credenciales ni
llamadas externas.

Leyenda: **U** = unitario sin Spring; **CTX** = contexto Spring con perfil `test`; **PG** =
PostgreSQL/Testcontainers (debe figurar en el guard de `.github/workflows/ci.yml`).

| Test | Criterio | Escenario | Resultado esperado | Tipo |
|---|---|---|---|---|
| `configuracionExisteCasoDeUsoDeLiquidacion` | C1 | Contexto `test`, sin base de datos | Un bean de `LiquidarComisionUseCase` y uno de `ComisionLiquidacionRepositoryPort` | CTX |
| `transaccionInexistenteSeRechazaSinPersistirNiAuditar` | C2 | Repositorio fake sin la transacción | `ValidacionException("transaccion", ...)`; sin fila ni auditoría | U |
| `ejecucionSimuladaNoGeneraComision` | C3 | `SolicitudLiquidacionComision.simulada=true` | Rechazo antes de leer la orden; sin fila ni auditoría | U |
| `transaccionSimuladaEnBaseSeRechazaAunqueElLlamadorDigaLoContrario` | C2, C3 | BD marca `simulada=TRUE`, solicitud dice `false` | `ValidacionException(\"transaccion\", ...)`; sin fila ni auditoría | U |
| `ordenDistintaALaDeLaTransaccionSeRechaza` | C2 | `ordenId` no coincide con `transaccion.orden_id` | `ValidacionException(\"transaccion\", ...)`; sin fila ni auditoría | U |
| `sinComisionistaTodaLaComisionEsParaLaPlataforma` | C4, I4 | Orden sin comisionista, 2% sobre 100 × 10 | Total 20.00 = plataforma 20.00 + comisionista 0.00 | U |
| `conComisionistaReparteSegunParametro` | C5, I4 | Orden con comisionista, reparto plataforma 60% | 12.00 + 8.00 = 20.00 con `comisionista_id` | U |
| `importesSumanElTotalConResiduo` | C6 | Total 875.50, comisión 2% | 17.51 = 10.51 + 7.00, sin pérdida por redondeo | U |
| `usaPreYCantidadRealesDeLaTransaccion` | C7 | Cantidad ejecutada 4, precio 175.50 | Total 702.00; no se usa la cantidad simulada | U |
| `segundaLiquidacionNoCreaOtraComisionNiOtraAuditoria` | C8, C25 | Dos liquidaciones de la misma transacción | Segunda `nueva=false`, resultado igual, una fila, una auditoría | U |
| `dosHilosConcurrentesSoloUnaComision` | C9 | Dos hilos con `CountDownLatch` | Una fila, una auditoría, mismos importes y trace en ambas respuestas | U |
| `reintentoConservaTraceIdYLiquidadaEn` | C10, C15 | Segunda liquidación con otro trace y otro reloj | `traceId` y `liquidadaEn` originales; sin auditoría nueva | U |
| `comisionistaSeLeeDeLaOrdenSnapshot` | C11 | Orden con comisionista snapshotado | El UUID de la orden se persiste y reparte | U |
| `ordenSinComisionistaNoReparteAunqueElInversionistaTengaUno` | C11 | Orden directa con asignación vigente posterior | Comisionista nulo, plataforma se queda el total | U |
| `ordenInexistenteSeRechaza` | C11 | Orden no registrada en el repositorio | `ValidacionException("orden", ...)`, sin fila | U |
| `detalleDeAuditoriaConservaImportesYComisionista` | C12 | Liquidación con comisionista | Detalle con porcentaje, importes, transacción, orden y comisionista | U |
| `redondeoMonetarioUsaDosDecimales` | C13 | Precio 175.005, cantidad 1 | Importes con escala 2 y `HALF_UP` | U |
| `horaDeLiquidacionVieneDelReloj` | C14 | `Clock.fixed(2026-11-29T10:15:30Z)` | `liquidadaEn` es ese instante | U |
| `traceIdSeGuardaEnLaComision` | C15 | `TrazabilidadPort` fijo | Fila y resultado comparten el trace | U |
| `parametrosAusentesUsanValoresPorDefecto` | C16 | `ParametrosPort` devuelve `Optional.empty()` | Se aplican 2.00% y 60.00% | U |
| `parametrosInvalidosSeTraducenAValidacion` | C17 | Reparto 150 | `ValidacionException("parametros", ...)`; sin fila ni auditoría | U |
| `cantidadOPrecioInvalidosSeRechazan` | C18 | Cantidad 0 y precio -1 | `ValidacionException` con campo `cantidad` / `precio` | U |
| `repositorioEnMemoriaSinBaseDeDatos` | C24 | Contexto `test` | El repositorio es `ComisionLiquidacionEnMemoriaAdapter` | CTX |
| `repartoCompletoALaPlataformaDejaCeroAlComisionista` | C29 | Reparto plataforma 100 con comisionista | Parte del comisionista 0.00; se cumple el CHECK | U |
| `restriccionesGarantizanUnaSolaComision` | C8, C23 | Segundo INSERT con la misma `transaccion_id` | `DO NOTHING`: `guardar` devuelve `false`, `contarPorTransaccion()==1` | PG |
| `restriccionesGarantizanSumaExacta` | C6 | UPDATE que rompe `monto_total = plataforma + comisionista` | `DataAccessException` | PG |
| `reintentoConservaLiquidadaEnYTraceId` | C10, C15, C23 | Segundo `guardar` con otro trace y otra hora | Fila original intacta | PG |
| `comisionSinComisionistaExigeMontoComisionistaCero` | C4, C28 | INSERT sin comisionista con residual 0.01 | `DataAccessException`; con 0.00 se acepta | PG |
| `liquidacionConComisionistaPersisteElDetalle` | C5, C12 | Orden con `comisionista_id` | Columnas de importes, porcentaje, `liquidada_en` y `trace_id` | PG |
| `ordenDirectaIgnoraLaAsignacionVigenteDelInversionista` / `datosDeLaOrdenSeLeenDelSnapshotAunqueElInversionistaCambieDeComisionista` | C11 | Asignación vigente creada después de la orden | La liquidación usa solo el snapshot de la orden | PG |
| `comisionRequiereTransaccionExistente` | C27 | INSERT con `transaccion_id` aleatorio | `DataAccessException` por FK | PG |
| `comisionTieneTraceIdTrasV18` | C19, C30 | Flyway aplica V18 sobre `main` | Las columnas `comision.trace_id` y `comision.orden_id` existen, admiten NULL y un INSERT sin ellas sigue funcionando | PG |
| `filaHeredadaSinDetalleSeDevuelveSinFallar` | C30 | Comisión previa sin `orden_id`, `liquidada_en` ni `trace_id` | Reintento devuelve `nueva=false` sin excepción ni auditoría; la orden del resultado viene de la solicitud | U |

## Notas de ejecución

- No hay `Thread.sleep`: la concurrencia se sincroniza con `CountDownLatch`.
- El reloj es `Clock.fixed` en unitarios; en PG se usa `Instant.parse("2026-11-29T10:15:30Z")`.
- Los UUID de transacción/orden/comisionista son de prueba; los importes se comparan con
  `isEqualByComparingTo` para ignorar la escala del `BigDecimal` del driver.
- La suite PG extiende `PostgresIntegrationSupport`, repite
  `@Testcontainers(disabledWithoutDocker = true)` y **elimina en `@AfterEach` solo las filas que
  creó**, porque el contenedor se comparte con `MigracionesIntegrationTest` (que cuenta filas
  globalmente). Añadir la clase a la lista `esperadas` de `.github/workflows/ci.yml`.
- La tabla y sus restricciones vienen de V14; V18 añade `comision.trace_id` y `comision.orden_id`
  nullable, con backfill desde `transaccion`. No se tocan las ramas de SCRUM-43 ni SCRUM-44.
- No se publica ningún evento de dominio nuevo: el detalle para reportes queda en `comision` y en
  la auditoría.

## Changelog de la revisión adversarial (ronda 1)

- `[A1-CRÍTICO]` Se añadió `existeTransaccion` al puerto y la validación previa; test
  `transaccionInexistenteSeRechazaSinPersistirNiAuditar`.
- `[A2-CRÍTICO]` El reintento devuelve el `trace_id` y la hora persistidos: tests
  `reintentoConservaTraceIdYLiquidadaEn` y `reintentoConservaLiquidadaEnYTraceId`.
- `[A3-CRÍTICO]` Se reutiliza la resta exacta de `CalculadoraComision` y se cubren los CHECK de la
  BD en `restriccionesGarantizanSumaExacta` y `comisionSinComisionistaExigeMontoComisionistaCero`.
- `[A4-MAYOR]` Auditoría solo si el INSERT creó fila; test `dosHilosConcurrentesSoloUnaComision`.
- `[A5-A7-MAYOR]` Sin cambios en SCRUM-43/44 y sin dependencia de SCRUM-52; en ronda 1 no se
  añadía migración, decisión revisada en la ronda 2 (V18).
- `[A8-MAYOR]` Limpieza propia en la suite PG para no romper recuentos globales.
- `[A9-MENOR]` Defaults de parámetros y traducción de errores: tests
  `parametrosAusentesUsanValoresPorDefecto` y `parametrosInvalidosSeTraducenAValidacion`.

## Changelog de la revisión adversarial (ronda 2)

- `[A10-CRÍTICO]` V14 no tenía `comision.orden_id`: V18 añade `orden_id` y `trace_id` nullable con
  backfill desde `transaccion`; test `comisionTieneTraceIdTrasV18`.
- `[A11-CRÍTICO]` Filas de SCRUM-43 sin detalle: el modelo tolera esos tres campos nulos; test
  `filaHeredadaSinDetalleSeDevuelveSinFallar`.
- `[A12-MAYOR]` Auditoría con valores nulos: `texto(...)` y protección de `traceId` en el detalle.
- `[A13-MAYOR]` `@AfterEach` elimina las filas propias de la suite PG para no afectar los recuentos
  globales de `MigracionesIntegrationTest`.

## Changelog de la revisión independiente (ronda 3)

- `[A14-CRÍTICO]` El reintento PG usa 30.00/0.00 sin comisionista para no violar el CHECK; el test
  `reintentoConservaLiquidadaEnYTraceId` ya no falla en CI.
- `[A15-MAYOR]` Condición de merge cumplida: #24 (V16) y #25 (V17) se fusionaron primero y V18 entra
  después, sin activar `out-of-order`.
- `[A16-MENOR]` `existeTransaccionReal` valida `simulada=FALSE` y `orden_id` en la BD: tests
  `transaccionSimuladaEnBaseSeRechazaAunqueElLlamadorDigaLoContrario` y
  `ordenDistintaALaDeLaTransaccionSeRechaza`.
- `[A17-MENOR]` `comisionTieneTraceIdTrasV18` ejerce `buscarPorTransaccion` sobre una fila heredada
  con `orden_id`, `liquidada_en` y `trace_id` nulos.
