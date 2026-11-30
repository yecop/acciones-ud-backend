# SCRUM-45 — Criterios verificables

Criterios derivados de la issue y del ADR
[`SCRUM-45-comisiones-liquidacion.md`](SCRUM-45-comisiones-liquidacion.md). Cada uno tiene una
condición observable y su verificación. La matriz de tests está en
[`SCRUM-45-tests.md`](SCRUM-45-tests.md).

Origen: **[I1]** persistir comisiones al confirmar la ejecución; **[I2]** distribuir entre
plataforma y comisionista; **[I3]** idempotencia; **[I4]** pruebas con y sin comisionista;
**[A]** decisión del ADR; **[R]** revisión adversarial.

### C1 — Caso de uso disponible [I1, A]

- **QUÉ:** existe `LiquidarComisionUseCase` con `liquidar(SolicitudLiquidacionComision)`.
- **CUÁNDO:** arranca el contexto con perfil `test`.
- **ENTONCES:** hay un solo bean del caso de uso y un solo puerto de repositorio.
- **Verificación:** `configuracionExisteCasoDeUsoDeLiquidacion` (CTX).

### C2 — La transacción real de la orden debe existir [I1, R-A1, R-A15]

- **QUÉ:** `existeTransaccionReal(transaccionId, ordenId)` se comprueba antes de calcular; la bandera
  `simulada` de la BD prevalece sobre la del llamador.
- **CUÁNDO:** la transacción no existe, es simulada o pertenece a otra orden.
- **ENTONCES:** `ValidacionException("transaccion", ...)`; sin fila ni auditoría.
- **Verificación:** `transaccionInexistenteSeRechazaSinPersistirNiAuditar`,
  `transaccionSimuladaEnBaseSeRechazaAunqueElLlamadorDigaLoContrario`,
  `ordenDistintaALaDeLaTransaccionSeRechaza` (U).

### C3 — Las ejecuciones simuladas no generan comisión [A, D3]

- **QUÉ:** `simulada=true` se rechaza.
- **CUÁNDO:** se intenta liquidar una transacción de SCRUM-44.
- **ENTONCES:** sin inserción, sin auditoría y sin comisionista consultado.
- **Verificación:** `ejecucionSimuladaNoGeneraComision` (U).

### C4 — Sin comisionista [I2, I4]

- **QUÉ:** `comisionista_id=NULL` y `monto_comisionista=0`; la plataforma se queda el total.
- **CUÁNDO:** no hay relación vigente o no hay `inversionistaId`.
- **ENTONCES:** se cumple el CHECK de V14 y el resultado expone cero para el comisionista.
- **Verificación:** `sinComisionistaTodaLaComisionEsParaLaPlataforma` (U),
  `comisionSinComisionistaExigeMontoComisionistaCero` (PG).

### C5 — Con comisionista [I2, I4]

- **QUÉ:** se guarda el `orden.comisionista_id` y su parte según `comision.reparto.plataforma`.
- **CUÁNDO:** la orden snapshotó un comisionista al crearla.
- **ENTONCES:** plataforma y comisionista son positivos y suman el total.
- **Verificación:** `conComisionistaReparteSegunParametro` (U),
  `liquidacionConComisionistaPersisteElDetalle` (PG).

### C6 — Suma exacta [I2]

- **QUÉ:** `monto_plataforma + monto_comisionista = monto_total` con escala 2.
- **CUÁNDO:** el reparto deja un residuo (p. ej. 17.51 = 10.51 + 7.00).
- **ENTONCES:** no hay pérdida por redondeo.
- **Verificación:** `importesSumanElTotalConResiduo` (U), `restriccionesGarantizanSumaExacta` (PG).

### C7 — Importes reales [I1, A]

- **QUÉ:** se usa `cantidad` y `precio` de la confirmación, no los de la simulación.
- **CUÁNDO:** la cantidad ejecutada difiere de la solicitada.
- **ENTONCES:** el total calculado corresponde a la ejecución real.
- **Verificación:** `usaPreYCantidadRealesDeLaTransaccion` (U).

### C8 — Una comisión por transacción [I1]

- **QUÉ:** `guardar` inserta como máximo una fila por `transaccionId`.
- **CUÁNDO:** se liquida dos veces la misma transacción.
- **ENTONCES:** la segunda llamada devuelve la fila existente y `nueva=false`.
- **Verificación:** `segundaLiquidacionNoCreaOtraComisionNiOtraAuditoria` (U),
  `restriccionesGarantizanUnaSolaComision` (PG).

### C9 — Idempotencia concurrente [I3]

- **QUÉ:** dos hilos con la misma transacción producen una fila y una auditoría.
- **CUÁNDO:** se sincronizan con `CountDownLatch`, sin `Thread.sleep`.
- **ENTONCES:** ambas respuestas tienen los mismos importes y trace; una sola fila y una sola
  auditoría; no hay excepción de unicidad.
- **Verificación:** `dosHilosConcurrentesSoloUnaComision` (U).

### C10 — Reintento sin mutar la fila [I3, R-A2]

- **QUÉ:** el upsert no sobreescribe `trace_id` ni `liquidada_en`.
- **CUÁNDO:** se repite la liquidación con otro trace y otro reloj.
- **ENTONCES:** se devuelven los valores originales y no se audita de nuevo.
- **Verificación:** `reintentoConservaTraceIdYLiquidadaEn` (U),
  `reintentoConservaLiquidadaEnYTraceId` (PG).

### C11 — Comisionista snapshot de la orden [I2, R-A6]

- **QUÉ:** se lee `orden.comisionista_id` y el inversionista de `orden.cuenta_id → cuenta_corretaje`.
- **CUÁNDO:** la orden existe (aunque la asignación del inversionista haya cambiado después).
- **ENTONCES:** su id se persiste; una orden directa no reparte aunque el inversionista tenga
  comisionista hoy; una orden inexistente se rechaza.
- **Verificación:** `comisionistaSeLeeDeLaOrdenSnapshot`,
  `ordenSinComisionistaNoReparteAunqueElInversionistaTengaUno`, `ordenInexistenteSeRechaza` (U),
  `ordenDirectaIgnoraLaAsignacionVigenteDelInversionista` (PG).

### C12 — Detalle para reportes [I1]

- **QUÉ:** la auditoría incluye transacción, orden, porcentaje, importes, comisionista y traceId;
  la fila conserva los mismos datos.
- **CUÁNDO:** se liquida por primera vez.
- **ENTONCES:** el detalle es consultable sin recalcular.
- **Verificación:** `detalleDeAuditoriaConservaImportesYComisionista` (U),
  `liquidacionConComisionistaPersisteElDetalle` (PG).

### C13 — Redondeo monetario [I2]

- **QUÉ:** escala 2 y `HALF_UP` heredados de `CalculadoraComision`.
- **CUÁNDO:** el precio/cantidad generan más decimales.
- **ENTONCES:** los importes tienen exactamente dos decimales.
- **Verificación:** `redondeoMonetarioUsaDosDecimales` (U).

### C14 — Hora de liquidación [A, D9]

- **QUÉ:** `liquidada_en` viene del `Clock` inyectado.
- **CUÁNDO:** se crea la comisión.
- **ENTONCES:** en tests es `2026-11-29T10:15:30Z`, no la hora real.
- **Verificación:** `horaDeLiquidacionVieneDelReloj` (U).

### C15 — Trazabilidad [I1]

- **QUÉ:** el `traceId` del `TrazabilidadPort` se guarda y se devuelve.
- **CUÁNDO:** se liquida y se reintenta.
- **ENTONCES:** todas las representaciones comparten el trace original.
- **Verificación:** `traceIdSeGuardaEnLaComision` (U),
  `reintentoConservaLiquidadaEnYTraceId` (PG).

### C16 — Parámetros por defecto [R-A9]

- **QUÉ:** si `ParametrosPort` no devuelve valores, se usan 2.00 y 60.00.
- **CUÁNDO:** perfil `test` sin base de datos.
- **ENTONCES:** la liquidación se completa con esos valores.
- **Verificación:** `parametrosAusentesUsanValoresPorDefecto` (U).

### C17 — Parámetros inválidos [R-A9]

- **QUÉ:** porcentaje o reparto fuera de 0..100 se traduce a `ValidacionException("parametros", ...)`.
- **CUÁNDO:** la configuración es inválida.
- **ENTONCES:** no se persiste ni se audita.
- **Verificación:** `parametrosInvalidosSeTraducenAValidacion` (U).

### C18 — Validación de entrada [I1]

- **QUÉ:** `cantidad < 1` o `precio <= 0` se rechazan.
- **CUÁNDO:** la confirmación trae datos inválidos.
- **ENTONCES:** `ValidacionException` con campo `cantidad` o `precio`.
- **Verificación:** `cantidadOPrecioInvalidosSeRechazan` (U).

### C19 — Migración V18 sin conflicto [R-A7]

- **QUÉ:** V18 añade `comision.trace_id VARCHAR(64)` y `comision.orden_id UUID`, ambos nullable, con
  backfill de la orden; V14 ya tiene tabla, PK y checks.
- **CUÁNDO:** se revisa el diff y se ejecuta Flyway sobre las migraciones de `main`.
- **ENTONCES:** no se reescribe V14 ni se depende del contenido de V16/V17.
- **Verificación:** revisión del diff y suite PG `comisionTieneTraceIdTrasV18`.

### C20 — Arquitectura hexagonal [A]

- **QUÉ:** dominio y aplicación no dependen de Spring ni de infraestructura.
- **CUÁNDO:** se ejecuta la suite completa.
- **ENTONCES:** `HexagonalArchitectureTest` sigue en verde.
- **Verificación:** suite existente `HexagonalArchitectureTest`.

### C21 — Sin movimientos de fondos [A, D11]

- **QUÉ:** no se escribe en `movimiento_fondos`.
- **CUÁNDO:** se revisa el diff.
- **ENTONCES:** la distribución queda registrada en `comision`, sin cuentas inventadas.
- **Verificación:** revisión del diff.

### C22 — Sin tocar SCRUM-43 ni SCRUM-44 [A, D1]

- **QUÉ:** no se modifican los PRs #24/#25 ni sus archivos.
- **CUÁNDO:** se revisa el diff contra `origin/main`.
- **ENTONCES:** el cambio es independiente y aplicable sobre `main`.
- **Verificación:** revisión del diff.

### C23 — Upsert JDBC [I3, D7]

- **QUÉ:** `INSERT ... ON CONFLICT (transaccion_id) DO NOTHING`.
- **CUÁNDO:** dos liquidaciones llegan a PostgreSQL.
- **ENTONCES:** una sola fila; la segunda llamada devuelve `false`.
- **Verificación:** `reintentoConservaLiquidadaEnYTraceId` (PG).

### C24 — Repositorio en memoria sin base [A]

- **QUÉ:** sin `JdbcTemplate` se usa el adaptador en memoria.
- **CUÁNDO:** perfil `test`.
- **ENTONCES:** el caso de uso queda cableado y usable en unitarios/CTX.
- **Verificación:** `repositorioEnMemoriaSinBaseDeDatos` (CTX).

### C25 — Resultado observable [A]

- **QUÉ:** `ResultadoLiquidacionComision.nueva()` distingue primera liquidación de reintento.
- **CUÁNDO:** se liquida y se repite.
- **ENTONCES:** `true` y luego `false`, con el resto de campos iguales.
- **Verificación:** `segundaLiquidacionNoCreaOtraComisionNiOtraAuditoria` (U).

### C26 — Inversionista de la orden, no de la solicitud [R-A6]

- **QUÉ:** el `inversionistaId` de la auditoría sale de la orden, nunca de la confirmación.
- **CUÁNDO:** la liquidación se registra.
- **ENTONCES:** el detalle de auditoría conserva al inversionista snapshotado aunque el llamador
  omita el suyo.
- **Verificación:** `detalleDeAuditoriaConservaImportesYComisionista` (U).

### C27 — FK de transacción en base [I1]

- **QUÉ:** `comision.transaccion_id` referencia `transaccion(id)`.
- **CUÁNDO:** se intenta una comisión huérfana por SQL directo.
- **ENTONCES:** PostgreSQL rechaza la inserción.
- **Verificación:** `comisionRequiereTransaccionExistente` (PG).

### C28 — CHECK de comisionista en base [I2]

- **QUÉ:** `comisionista_id=NULL` exige `monto_comisionista=0`.
- **CUÁNDO:** se inserta un residual sin comisionista.
- **ENTONCES:** PostgreSQL rechaza la inserción.
- **Verificación:** `comisionSinComisionistaExigeMontoComisionistaCero` (PG).

### C29 — Reparto 100% plataforma [I2]

- **QUÉ:** con comisionista y `reparto.plataforma=100`, su parte es cero.
- **CUÁNDO:** el parámetro se fija en 100.
- **ENTONCES:** se cumple el CHECK y la plataforma recibe el total.
- **Verificación:** `repartoCompletoALaPlataformaDejaCeroAlComisionista` (U).

### C30 — Filas heredadas sin detalle [R-A11]

- **QUÉ:** `ComisionLiquidada` admite `ordenId`, `liquidadaEn` y `traceId` nulos en filas creadas
  por SCRUM-43; los importes siguen siendo obligatorios y exactos.
- **CUÁNDO:** se reintenta una transacción que ya tenía comisión insertada sin esos datos.
- **ENTONCES:** se devuelve la fila existente con `nueva=false`, sin excepción ni auditoría nueva.
- **Verificación:** `filaHeredadaSinDetalleSeDevuelveSinFallar` (U),
  `comisionTieneTraceIdTrasV18` (PG).

### C31 — Suite PostgreSQL en el guard de CI [A]

- **QUÉ:** `ComisionLiquidacionPostgresIntegrationTest` se añade a la lista `esperadas`.
- **CUÁNDO:** corre el workflow de CI.
- **ENTONCES:** la suite se ejecuta (no se omite) y el guard pasa.
- **Verificación:** diff de `.github/workflows/ci.yml` y check de PR en verde.
