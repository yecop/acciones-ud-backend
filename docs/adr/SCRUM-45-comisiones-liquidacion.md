# SCRUM-45 — Persistir comisiones y distribuirlas entre plataforma y comisionista

**Estado:** ACEPTADA (tras revisión adversarial, rondas 1–3).
**Responsable propuesto:** guayaba-dev.
**Rama:** `feature/SCRUM-45-comisiones-liquidacion`, creada desde `origin/main` (`500e796`).
**Dependencias:** SCRUM-33 (puertos compartidos), SCRUM-32 (`comision`, `comisionista`,
`asignacion_comisionista`), SCRUM-37 (`CalculadoraComision`, parámetros), SCRUM-43 (origen de las
transacciones reales; PR #24 abierto, **no mergeado**), SCRUM-44 (excluye ejecuciones simuladas;
PR #25 abierto, **no mergeado**). No se reabre, fusiona ni reutiliza código de esos PRs.

## Contexto

En `main` no existe un flujo que confirme ejecuciones: el único endpoint de órdenes es la
simulación de SCRUM-37, que no escribe en base de datos. Las transacciones reales las crea SCRUM-43
en una rama no mergeada (`OrdenAlpacaJdbcAdapter`, que ya inserta `comision` con todo para la
plataforma), y las transacciones simuladas las crea SCRUM-44 en otra rama no mergeada (sin
comisión). El esquema de `main` ya contiene todo lo necesario:

- `comision.transaccion_id` es PRIMARY KEY → como máximo una comisión por transacción.
- `CHECK (monto_total = monto_plataforma + monto_comisionista)`.
- `CHECK ((comisionista_id IS NULL AND monto_comisionista = 0) OR comisionista_id IS NOT NULL)`.
- `comision` ya tiene `porcentaje`, `monto_*`, `comisionista_id` y `liquidada_en`, pero **no tiene
  `trace_id` ni `orden_id`**: V18 añade ambas como nullable y hace backfill de `orden_id` desde
  `transaccion.orden_id`, sin reescribir V14 ni afectar los INSERT existentes de SCRUM-43.
- `liquidada_en` y los movimientos `LIQUIDACION` están reservados en el esquema pero nadie los
  escribía.

La numeración de migraciones está disputada: V16 la usa SCRUM-43 (y otras ramas), V17 la usa
SCRUM-44. V18 es la siguiente versión libre y **no depende del contenido** de esas migraciones.

## Decisión

| ID | Decisión | Justificación |
|---|---|---|
| D1 | Implementar un caso de uso reutilizable `LiquidarComisionUseCase` sobre `main`, sin tocar SCRUM-43 ni SCRUM-44. | Permite avanzar con la dependencia «43» declarada sin fusionar su PR; el hook se conecta cuando se integre ese flujo. |
| D2 | La entrada es una `SolicitudLiquidacionComision` con los datos ya conocidos al confirmar: `transaccionId`, `ordenId`, `inversionistaId`, `cantidad`, `precio`, `lado`, `ejecutadaEn`, `simulada`, `actorId`. | El llamador (confirmación de ejecución) tiene esos datos; evita consultas adicionales y acoplamiento con la tabla `orden`. |
| D3 | Rechazar `simulada=true` con `ValidacionException("transaccion", ...)` antes de persistir. | SCRUM-44 declara explícitamente que sus ejecuciones no generan comisión; la liquidación es para transacciones reales. |
| D4 | Reutilizar `CalculadoraComision` con `cantidad` y `precio` **reales** de la transacción, no con el precio estimado de la simulación. | SCRUM-37 ya garantiza escala 2, `HALF_UP` y que plataforma + comisionista = total exacto. |
| D5 | Leer `comision.porcentaje` (por defecto `2.00`) y `comision.reparto.plataforma` (por defecto `60.00`) de `ParametrosPort`. | Son las claves ya sembradas en V6 y usadas por SCRUM-37; no se inventa configuración nueva. |
| D6 | Resolver el comisionista con `AccesoComisionistaPort.comisionistaVigenteDe(inversionistaId)`; si no hay relación vigente, `comisionista_id=NULL` y `monto_comisionista=0`. | El puerto compartido ya existe en `main`; SCRUM-52 lo implementa con `asignacion_comisionista`, sin que SCRUM-45 dependa de esa rama. |
| D7 | Persistir en `comision` mediante `INSERT ... ON CONFLICT (transaccion_id) DO NOTHING`; `guardar` devuelve `true` solo si insertó. | Idempotente ante reintentos y concurrencia; conserva `liquidada_en` y `trace_id` originales. |
| D8 | Preconsulta `buscarPorTransaccion` dentro de `TransaccionPort`: si ya existe, devolverla sin recalcular ni auditar. | El resultado del reintento es idéntico y no se duplica la auditoría. |
| D9 | `liquidada_en` sale de un `Clock` inyectado (fijo en tests); el `trace_id` del `TrazabilidadPort` se guarda en la fila y se devuelve en el reintento. | Trazabilidad y reproducibilidad, igual que en SCRUM-44. |
| D10 | Auditoría `LIQUIDACION_COMISION` una sola vez, con importes, porcentaje, comisionista y transacción en el detalle. | «Conservar el detalle para reportes» sin añadir un evento de dominio nuevo ni tocar `Eventos`. |
| D11 | No crear movimientos de `movimiento_fondos`. | La tabla exige una cuenta de destino para plataforma/comisionista, que no está definida en `main`; la distribución queda registrada como importes en `comision`. |
| D12 | Sin endpoint REST y sin cambios en `application.yml`; V18 añade `comision.trace_id` y `comision.orden_id` nullable. | Evita solapamiento con SCRUM-43/44/52: un INSERT que no mencione esas columnas sigue siendo válido. |

## Contrato

```java
// application/port/in
ResultadoLiquidacionComision liquidar(SolicitudLiquidacionComision solicitud);

// application/dto (records inmutables)
SolicitudLiquidacionComision(UUID transaccionId, UUID ordenId, UUID inversionistaId,
                             int cantidad, BigDecimal precio, LadoOrden lado,
                             Instant ejecutadaEn, boolean simulada, UUID actorId)
ResultadoLiquidacionComision(UUID transaccionId, UUID ordenId, BigDecimal porcentaje,
                             BigDecimal montoTotal, BigDecimal montoPlataforma,
                             BigDecimal montoComisionista, UUID comisionistaId,
                             Instant liquidadaEn, String traceId, boolean nueva)

// application/port/out
interface ComisionLiquidacionRepositoryPort {
    Optional<ComisionLiquidada> buscarPorTransaccion(UUID transaccionId);
    boolean existeTransaccion(UUID transaccionId);
    boolean guardar(ComisionLiquidada comision); // true solo si insertó
    int contarPorTransaccion(UUID transaccionId);
}

// domain/model
ComisionLiquidada(UUID transaccionId, UUID ordenId, BigDecimal porcentaje,
                  BigDecimal montoTotal, BigDecimal montoPlataforma,
                  BigDecimal montoComisionista, UUID comisionistaId,
                  Instant liquidadaEn, String traceId)
```

`SolicitudLiquidacionComision` valida identificadores y `cantidad >= 1`, `precio > 0`,
`ejecutadaEn` no nulo y `simulada == false`. El resultado expone `nueva=true` solo en la primera
liquidación.

## Flujo

1. Validar la solicitud y captures el `traceId`.
2. Dentro de `TransaccionPort`: si no existe la transacción, fallar con `ValidacionException`.
3. Si ya hay comisión, devolverla (traceId y `liquidada_en` persistidos), sin auditoría.
4. Resolver comisionista vigente (si hay `inversionistaId`) y leer parámetros.
5. Calcular con `CalculadoraComision` y construir `ComisionLiquidada`.
6. Insertar con `ON CONFLICT DO NOTHING`; auditar solo si la inserción creó fila.
7. Devolver el registro persistido.

## Revisión adversarial (ronda 1)

| ID | Sev. | Hallazgo | Corrección aplicada |
|---|---|---|---|
| A1 | CRÍTICO | Llamar a la liquidación con una transacción inexistente crearía una comisión huérfana en el adaptador en memoria y sólo fallaría por FK en JDBC. | `existeTransaccion` en el puerto y rechazo `ValidacionException("transaccion", ...)` antes de calcular. |
| A2 | CRÍTICO | Si el reintento usara el `traceId` de la nueva petición, el resultado no coincidiría con la fila. | El resultado siempre usa `traceId` persistido; `DO NOTHING` no sobrescribe `liquidada_en`. |
| A3 | CRÍTICO | El esquema exige `monto_comisionista=0` sin comisionista; un reparto mal configurado podría generar un valor residual. | Se reutiliza la resta exacta de `CalculadoraComision` (`UNNECESSARY`) y se validan los parámetros; test PG del CHECK. |
| A4 | MAYOR | Dos hilos podrían auditar dos veces aunque la PK evite la segunda fila. | Auditoría condicionada al booleano devuelto por `guardar`; test de concurrencia con `CountDownLatch`. |
| A5 | MAYOR | SCRUM-43 ya inserta `comision` con todo para plataforma; duplicar la lógica generaría dos dueños. | SCRUM-45 **no modifica** ese adaptador: expone el caso de uso y documenta que el hook se conecta al integrar SCRUM-43, con `DO NOTHING` compatible con la fila existente. |
| A6 | MAYOR | Usar `asignacion_comisionista` directamente acoplaría SCRUM-45 a SCRUM-52. | Se usa el puerto compartido `AccesoComisionistaPort`, implementado hoy en memoria y por SCRUM-52 en el futuro. |
| A7 | MAYOR | Reutilizar V16/V17 chocaría con ramas abiertas; no guardar el trace ni la orden impediría el reintento trazable y el reporte. | V18 añade `comision.trace_id VARCHAR(64)` y `comision.orden_id UUID`, ambos nullable y con backfill de la orden; no depende de V16/V17 ni rompe INSERTs ajenos. |
| A8 | MAYOR | La suite PG compartiría contenedor con `MigracionesIntegrationTest`, que cuenta filas globalmente. | `@AfterEach` elimina únicamente las filas creadas por la suite, patrón ya validado en SCRUM-44. |
| A9 | MENOR | Los parámetros pueden faltar o ser inválidos en el perfil `test`. | Defaults `2.00`/`60.00` y traducción de `IllegalArgumentException` a `ValidacionException("parametros", ...)`. |

### Revisión adversarial (ronda 2, tras la implementación)

| ID | Sev. | Hallazgo | Corrección aplicada |
|---|---|---|---|
| A10 | CRÍTICO | V14 no tiene `comision.orden_id`, pero el JDBC y el modelo lo usaban: el INSERT fallaría en PostgreSQL. | V18 añade `orden_id` y `trace_id` nullable, con backfill desde `transaccion.orden_id`. |
| A11 | CRÍTICO | Las filas que SCRUM-43 inserta no tienen `liquidada_en`, `orden_id` ni `trace_id`: el reintento lanzaría una excepción al leerlas. | `ComisionLiquidada` admite esos tres campos nulos solo para filas heredadas; los importes siguen siendo estrictos. Test `filaHeredadaSinDetalleSeDevuelveSinFallar`. |
| A12 | MAYOR | `Map.of` de la auditoría rechaza valores nulos al reliquidar una fila heredada. | `texto(...)` convierte a cadena vacía los campos opcionales; `traceId` se protege por separado. |
| A13 | MAYOR | La suite PG podía dejar filas que rompieran los recuentos globales de `MigracionesIntegrationTest`. | `@AfterEach` elimina comisión, transacción, orden, cuenta y usuarios creados por la suite. |

### Revisión independiente (ronda 3)

| ID | Sev. | Hallazgo | Corrección aplicada |
|---|---|---|---|
| A14 | CRÍTICO | El test PG construía una comisión de 18.00/12.00 sin `comisionistaId`, lo que viola el CHECK del dominio y haría fallar CI. | El reintento usa 30.00/0.00 sin comisionista; los importes siguen siendo distintos de la fila original. |
| A15 | MAYOR | V18 crea un salto de versión si este PR se fusiona antes que #24/#25: Flyway con `outOfOrder=false` rechazaría V16/V17 después. | B2 pasa a ser condición de merge: fusionar primero SCRUM-43/44 o renumerar sus migraciones. |
| A16 | MENOR | La solicitud confiaba en la flag `simulada` del llamador y no verificaba la orden. | `existeTransaccionReal(transaccionId, ordenId)` consulta `simulada=FALSE` y `orden_id` en la BD; tests dedicados. |
| A17 | MENOR | La suite PG no ejercitaba `leer(ResultSet)` con una fila heredada con NULLs. | `comisionTieneTraceIdTrasV18` ahora llama a `buscarPorTransaccion` y verifica los tres campos nulos. |

## Bloqueos

| ID | Estado | Descripción | Salida |
|---|---|---|---|
| B1 | RESUELTO | No hay flujo de confirmación en `main`. | Se publica `LiquidarComisionUseCase`; la integración con SCRUM-43 se hará al fusionar ese PR, sin tocarlo aquí. |
| B2 | CONDICIÓN DE MERGE | V16 y V17 están ocupadas por SCRUM-43 (#24) y SCRUM-44 (#25). | V18 no depende de su contenido, pero Flyway con `outOfOrder=false` exige que **#24 y #25 se fusionen antes que este PR**; si este PR se fusiona primero, hay que renumerar V16/V17 a V19/V20 en esas ramas. No se activa `out-of-order` en producción. |
| B3 | RESUELTO | No hay implementación JDBC de `AccesoComisionistaPort` en `main`. | Se usa el puerto compartido; en `test` el adaptador en memoria permite simular la asignación. |
| B4 | RESUELTO | Docker no está disponible en local. | Las suites PG se omiten en local y el guard de CI exige que se ejecuten allí. |

## Alcance

Incluye: modelo de dominio, puertos, caso de uso, adaptadores JDBC y en memoria, migración V18
(`comision.trace_id` y `comision.orden_id`, ambas nullable), configuración de beans, auditoría,
tests unitarios/CTX/PG y documentación.
Excluye: endpoint REST, creación de transacciones, movimientos de fondos, comisiones sobre
ejecuciones simuladas y cambios en SCRUM-43, SCRUM-44 o SCRUM-52.
