# SCRUM-49 — Reportes por perfil

**Estado:** DISEÑO CONGELADO — dos rondas adversariales cerradas
**Rama:** `feature/SCRUM-49-reportes-por-perfil`
**Decisiones confirmadas:** generación bajo demanda, JSON; roles inversionista y comisionista;
ventana `[desde, hasta)` en instantes ISO-8601 UTC; incluir ejecuciones simuladas; sumar movimientos
solo cuando `estado=COMPLETADO`.

## Contexto verificado

- SCRUM-49 pide consultar órdenes, transacciones, comisiones y movimientos por periodos, proteger el
  alcance por usuario/rol, cuadrar totales con las fuentes y manejar periodos vacíos y límites.
- SAD RF-25/CU-32 y `API_Endpoints_AccionesUD_2.pdf` también mencionan otros perfiles y formatos
  PDF/CSV, pero el contrato de formato está marcado como asunto abierto. El usuario confirmó esta
  entrega como **bajo demanda JSON** para **inversionistas y comisionistas**. No se implementa entrega
  automática, PDF, CSV ni reporte empresarial en SCRUM-49.
- El SAD define la comisión como porcentaje del valor `precio × cantidad`; el plan de pruebas
  confirma para una compra que el débito es el valor de la acción más la comisión. La aclaración del
  usuario confirma que el costo incluye esa tasa por operación. El código actual de `Posicion` calcula
  el costo del portafolio sin comisión; este reporte seguirá la regla acordada aquí y no cambiará ese
  módulo.
- No hay módulo de reportes ni esquema JSON previo en `main`. Las fuentes existentes son `orden`,
  `transaccion`, `comision` y `movimiento_fondos`; `transaccion.simulada` distingue simulaciones.

## Decisiones

| ID | Decisión |
|---|---|
| D1 | Crear `GET /api/v1/reportes/usuario?desde&hasta` para `INVERSIONISTA` y `GET /api/v1/reportes/comisionista?clienteId&desde&hasta` para `COMISIONISTA`. No se acepta un `usuarioId` para el inversionista: se deriva del principal autenticado. La autorización del comisionista y la resolución de cuenta se ejecutan dentro del mismo snapshot `REPEATABLE_READ` que consulta datos. Si no tiene acceso en ese snapshot, se responde 404 para no revelar la cuenta. |
| D2 | Responder solo JSON. Cada respuesta incluye `desde`, `hasta`, `cuentaId`, `pagina`, `tamano`, `ordenes`, `transacciones`, `comisiones`, `movimientos`, `resumenPorDia` y `gananciaPerdidaRealizada`. Cada grupo tiene `totalRegistros`, agregados calculados sobre todo el periodo, `registros` solo de la página solicitada y `pagina`/`tamano`. Colecciones sin filas son `[]`; conteos y montos son cero con escala monetaria de 2 decimales. La ruta entrega todos los grupos; no admite `tipo`, porque SCRUM-49 pide los cuatro conjuntos en una misma respuesta; esta decisión reemplaza explícitamente el parámetro `tipo` del borrador de API. |
| D3 | Validar instantes RFC-3339/ISO-8601 con offset y normalizarlos a UTC. El periodo es semiabierto `[desde, hasta)`: se acepta `desde == hasta` como periodo vacío y se rechaza `desde > hasta`. |
| D4 | Filtrar órdenes por `orden.creada_en`, transacciones y P&L por `transaccion.ejecutada_en`, comisiones por `comision.liquidada_en`, y movimientos completados por `completado_en` (fallback `creado_en`); movimientos no completados por `creado_en`. Todos los predicados usan `>= desde AND < hasta`. |
| D5 | INV consulta únicamente la cuenta cuyo `inversionista_id` coincide con el principal. COM consulta únicamente la cuenta indicada y solo si `AccesoComisionistaPort` confirma relación vigente, comisionista activo y certificación vigente. La relación vigente autoriza consultar todo el historial del portafolio, incluso movimientos anteriores a `asignada_en`; esa fecha no recorta el periodo consultable. Los demás roles reciben 403. |
| D6 | Los reportes incluyen todos los estados de órdenes y movimientos; muestran los estados para poder interpretar conteos. `montoCompletado` expresa flujo externo neto: `DEPOSITO` suma, `RETIRO` resta y los movimientos internos (`RESERVA`, `LIBERACION`, `LIQUIDACION`) no alteran el neto; solo cuenta filas `COMPLETADO`. La columna `monto` de cada fila permanece positiva según el esquema. Las transacciones `simulada=true` se incluyen y se identifican explícitamente; no se generan comisiones simuladas, conforme al contrato de SCRUM-44. |
| D7 | P&L del periodo significa **P&L realizado por ventas ejecutadas dentro del periodo**, no variación no realizada de la posición actual. Se recorre el historial por cuenta, activo y flag `simulada` en orden `(ejecutada_en, id)` para mantener inventarios y costo promedio ponderado separados entre simulación y operación real. Una compra añade `cantidad × precio + comisión` al costo; una venta reconoce `cantidad × precio − comisión` como ingreso y resta el costo promedio de las unidades vendidas. La comisión se une por transacción y se atribuye a la fecha de ejecución de esa transacción aunque `liquidada_en` sea posterior al fin del periodo; así el P&L histórico no depende de cuándo se liquidó. Para simuladas o filas sin comisión se usa cero. Se separa el agregado en `real` y `simulada`. Importes a 2 decimales `HALF_UP`; divisiones de costo por unidad a 8 decimales `HALF_UP`. |
| D8 | Las comisiones se muestran como fuente con porcentaje, monto total, monto plataforma y monto comisionista. INV ve las de sus transacciones; COM ve solo las filas asociadas a ese comisionista y su parte, sin exponer montos de otros comisionistas. |
| D9 | `ReportesRepositoryPort` es de lectura y el adaptador JDBC agrega por cuenta y periodo. Evitar joins que multipliquen filas por ejecuciones o historial: cada familia se consulta/agrega por separado. No se añade migración ni se modifica la escritura de órdenes, ejecuciones, comisiones o movimientos. |
| D10 | La lectura completa del reporte corre en una sola transacción PostgreSQL `REPEATABLE_READ`; las cuatro familias, el P&L y el detalle ven un mismo snapshot. El port específico `ReportesSnapshotPort` evita cambiar el contrato compartido de SCRUM-33; su implementación usa `TransactionTemplate` con aislamiento repetible. |
| D11 | No cachear resultados. Cada petición inicia un snapshot nuevo y ve datos confirmados antes de la petición. |
| D12 | Cada grupo pagina sus registros con `pagina` (0 por defecto) y `tamano` (50 por defecto, máximo 200). Los agregados y `totalRegistros` siempre cubren todo el periodo y no cambian al paginar. El orden es fecha de evento ascendente y después id. |
| D13 | `volumenBrutoReal` y `volumenBrutoSimulado` son `cantidad_ejecutada × precio_ejecucion`, sin comisión. Comisiones muestran solo las liquidadas (`liquidada_en` dentro del periodo) como grupo fuente; el P&L usa comisión asociada a la transacción por fecha de ejecución según D7. |
| D14 | `resumenPorDia` es una lista ascendente con campos exactos `fecha`, `ordenes`, `transacciones`, `volumenBrutoReal`, `volumenBrutoSimulado`, `comisionesTotal`, `movimientosCompletados`, `montoMovimientosCompletados`, `gananciaPerdidaRealizadaReal` y `gananciaPerdidaRealizadaSimulada`. Agrupa por fecha UTC del evento: creación de orden, ejecución, liquidación de comisión, y fecha efectiva del movimiento (si es `COMPLETADO`, `completado_en` con fallback a `creado_en`; en otro caso, `creado_en`). El resumen de periodo se mantiene además en cada agregado. |

## Contrato JSON

Las dos rutas devuelven el mismo contrato, con identificadores de alcance distintos:

```json
{
  "desde": "2026-01-01T00:00:00Z",
  "hasta": "2026-02-01T00:00:00Z",
  "cuentaId": "uuid",
  "pagina": 0,
  "tamano": 50,
  "ordenes": {"totalRegistros": 0, "porEstado": {}, "registros": [], "pagina": 0, "tamano": 50},
  "transacciones": {"totalRegistros": 0, "volumenBrutoReal": "0.00", "volumenBrutoSimulado": "0.00", "registros": [], "pagina": 0, "tamano": 50},
  "comisiones": {"totalRegistros": 0, "total": "0.00", "plataforma": "0.00", "comisionista": "0.00", "registros": [], "pagina": 0, "tamano": 50},
  "movimientos": {"totalRegistros": 0, "completados": 0, "montoCompletado": "0.00", "porEstado": {}, "registros": [], "pagina": 0, "tamano": 50},
  "resumenPorDia": [],
  "gananciaPerdidaRealizada": {"real": "0.00", "simulada": "0.00"}
}
```

Los registros paginados incluyen id, fecha de evento, ticker/lado/tipo/estado cuando aplican e
importes fuente. `resumenPorDia` contiene la fecha UTC y los conteos/volúmenes/montos descritos en
D14. No se devuelven trace IDs ni referencias externas sensibles. Una ruta responde todos los
grupos; se registra esta reducción del contrato API inicial.

## Flujo

1. Autenticar y validar rol, `desde` y `hasta` sin resolver todavía cuenta ajena.
2. Abrir snapshot PostgreSQL `REPEATABLE_READ`.
3. Dentro de ese snapshot, resolver cuenta propia (INV) o autorizar relación vigente y resolver cuenta
   (COM); denegar la petición en el mismo snapshot si la relación ya terminó.
4. Consultar cada conjunto fuente dentro de `[desde, hasta)` y la historia previa necesaria para
   costo promedio ponderado.
5. Construir colecciones y agregados con la misma población de filas; calcular flujos completados y
   P&L realizado por separado para real/simulado.
6. Responder JSON, incluso cuando no hay filas.

## Seguridad y datos

- Todas las consultas parametrizan valores; no se construyen cláusulas SQL con entrada del usuario.
- Los errores no incluyen SQL, parámetros de conexión, secretos ni contenido de credenciales.
- El `clienteId` no sustituye la autorización de relación activa.
- No incluir datos de otra cuenta en totales ni resultados.

## Riesgos conocidos

- El P&L usa el método de costo promedio ponderado con comisiones, expresamente fijado para este
  reporte. No representa mark-to-market ni sustituye el P&L existente del portafolio.
- Los reportes automáticos mensuales/diarios y Junta Directiva quedan fuera de esta entrega, según el
  contrato de SCRUM-49 confirmado para ejecución bajo demanda.

## Revisión adversarial (ronda 1)

| ID | Severidad | Hallazgo | Cambio marcado |
|---|---|---|---|
| A1 | CRÍTICO | Cuatro lecturas separadas podían mezclar snapshots y descuadrar totales. | D10: snapshot único `REPEATABLE_READ`; test `lecturaConcurrenteConservaUnSnapshot`. |
| A2 | MAYOR | El promedio podía mezclar real y simulada. | D7 separa inventario por `simulada`; test con mismo ticker y costos distintos. |
| A3 | MAYOR | Comisión liquidada tras `hasta` podía cambiar P&L histórico. | D7 atribuye fee al `ejecutada_en` de transacción, independiente de `liquidada_en`; test de liquidación posterior. |
| A4 | MAYOR | Campos JSON, volumen y páginas incompletos o no coherentes. | D2/D12/D13 fijan nombres, volumen bruto por tipo, agregados sobre todo el periodo y filas paginadas; tests de paginación. |
| A5 | MAYOR | Respuesta no acotada. | D12: página 0/50, máximo 200 por grupo; test de agregados invariantes a página y validación de tamaño. |
| A6 | MENOR | La API inicial mencionaba `tipo`. | D2 registra la decisión de SCRUM-49 de devolver todos los grupos, sin `tipo`; test de contrato. |
| A7 | MENOR | Faltaban errores de fecha y parámetros. | C5/matriz añaden ausentes, formato inválido y rango invertido con 400. |

## Revisión adversarial (ronda 2)

| ID | Severidad | Hallazgo | Cambio marcado |
|---|---|---|---|
| B1 | CRÍTICO | Autorización y lectura podían observar estados distintos de la relación. | D1/flujo sitúan autorización y resolución de cuenta dentro del snapshot; C12 añade carrera de terminación concurrente. |
| B2 | MENOR | El esquema de `resumenPorDia` no estaba cerrado. | D14 enumera todos los campos; `reporteJSONContieneGruposYAgregados` valida nombres y valores. |

**Convergencia:** ambas rondas de crítica se cerraron con decisiones y pruebas concretas. ADR y criterios
congelados antes de implementación.
