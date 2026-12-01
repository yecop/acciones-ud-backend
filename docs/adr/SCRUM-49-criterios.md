# SCRUM-49 — Criterios de aceptación verificables

Cada criterio tiene al menos un test ejecutable en `SCRUM-49-tests.md`. Los reportes de esta entrega
son bajo demanda y JSON para inversionistas y comisionistas.

### C1 — Acceso por perfil y propiedad

- **CUÁNDO:** solicita un inversionista autenticado o un comisionista con `clienteId`.
- **ENTONCES:** el inversionista recibe solo su propia cuenta; el comisionista solo una cuenta con
  relación vigente y certificación activa. Usuarios sin rol admitido reciben 403; un comisionista sin
  relación vigente recibe 404.
- **Verificación:** `reportesRespetanRolYAlcanceDeCuenta` y
  `comisionistaVeMovimientosAnterioresAlInicioDeLaRelacion` (PG).

### C2 — Contrato bajo demanda JSON

- **CUÁNDO:** petición válida a `/api/v1/reportes/usuario` o `/comisionista`.
- **ENTONCES:** 200 `application/json` con `desde`, `hasta`, cuenta, órdenes, transacciones,
  comisiones, movimientos, `resumenPorDia`, P&L realizado y metadatos de página; los agregados
  cubren el periodo completo, los registros solo la página. La respuesta contiene todos los grupos.
- **Verificación:** `reporteJSONContieneGruposYAgregados` (PG).

### C3 — Totales concuerdan con fuente

- **CUÁNDO:** la BD contiene órdenes, transacciones reales y simuladas, comisiones y movimientos de
  varios estados dentro y fuera del periodo.
- **ENTONCES:** conteos/volúmenes de transacciones, desglose de comisión, conteos por estado y monto
  de movimientos completados coinciden exactamente con consultas directas de las tablas fuente, sin
  duplicación por joins. Los agregados no cambian al solicitar otra página; todas las consultas del
  reporte ven un mismo snapshot PostgreSQL.
- **Verificación:** `totalesCoincidenConLasFilasFuente`, `lecturaConcurrenteConservaUnSnapshot` y
  `agregadosNoCambianAlPaginar` (PG).

### C4 — Límites y zona de periodo

- **CUÁNDO:** hay filas exactamente en `desde`, exactamente en `hasta`, y fechas equivalentes con
  offset distinto de UTC.
- **ENTONCES:** se incluye el límite inicial, se excluye el final, y los offsets equivalentes
  producen la misma ventana UTC. `desde == hasta` es válido y vacío; campos ausentes o malformados
  son 400 `VALIDACION_FALLIDA`.
- **Verificación:** `periodoUTCIncluyeDesdeYExcluyeHasta` (PG).

### C5 — Periodo vacío y validación de rango

- **CUÁNDO:** no hay fuentes en el periodo, `desde == hasta`, o `desde > hasta`.
- **ENTONCES:** periodo vacío devuelve colecciones vacías y agregados cero; igualdad también es un
  rango vacío; rango invertido devuelve 400 `VALIDACION_FALLIDA` sin consulta de datos.
- **Verificación:** `periodoVacioDevuelveCeros` y `parametrosPeriodoInvalidosSeRechazan` (PG).

### C6 — Movimientos realizados

- **CUÁNDO:** existen movimientos completados, pendientes, fallidos y cancelados.
- **ENTONCES:** todos aparecen dentro de su ventana temporal y los conteos por estado reflejan las
  cuatro categorías. `montoCompletado` calcula el flujo neto externo: depósitos suman, retiros restan
  y movimientos internos (`RESERVA`, `LIBERACION`, `LIQUIDACION`) no alteran el neto; todos requieren
  estado `COMPLETADO`. La fecha de un movimiento no completado es `creado_en`, aunque tenga
  `completado_en`.
- **Verificación:** `movimientosSoloSumanCompletados` y `movimientoNoCompletadoUsaFechaDeCreacion` (PG).

### C7 — Transacciones simuladas

- **CUÁNDO:** existen transacciones `simulada=true` y `false`.
- **ENTONCES:** ambas se incluyen, se diferencian en registros y agregados; las simuladas no
  inventan una comisión.
- **Verificación:** `transaccionesSimuladasSeIncluyenSinComisionInventada` (PG).

### C8 — P&L realizado con comisión

- **CUÁNDO:** una cuenta compra y vende el mismo ticker a precios distintos con comisión y otra
  venta queda fuera del periodo.
- **ENTONCES:** costo de compra = valor bruto + comisión; ingreso de venta = valor bruto − comisión;
  la venta reconoce la diferencia contra el costo promedio ponderado histórico. Solo ventas del
  periodo cuentan; promedio real y simulado son independientes; comisión liquidada después del
  periodo se atribuye a la ejecución original; el resultado se separa en real y simulado y redondea
  a dos decimales.
- **Verificación:** `pnlRealizadoUsaCostoPromedioIncluyendoComision` y
  `pnlSeparaInventarioRealYSimuladoYConservaFeeHistorica` y
  `pnlVentasParcialesConservaPrecisionDelCostoPromedio` (PG).

### C9 — Comisionista no ve comisiones ajenas

- **CUÁNDO:** hay comisiones propias y de otro comisionista para cuentas distintas.
- **ENTONCES:** solo se devuelven las comisiones de las órdenes del comisionista autorizado y su
  parte; no se filtra por el parámetro `clienteId` sin validar la relación.
- **Verificación:** `comisionistaSoloVeSusClientesYComisiones` (PG).

### C10 — Lectura fresca y segura

- **CUÁNDO:** se consulta, se agrega una transacción/movimiento y se vuelve a consultar; también se
  envía un `clienteId` ajeno o inválido.
- **ENTONCES:** la segunda consulta ve el cambio; los parámetros inválidos/ajenos se rechazan sin
  filtrar datos ni exponer SQL/secretos.
- **Verificación:** `consultaPosteriorVeNuevosRegistros` y
  `clienteAjenoNoFiltraDatosNiDetallesInternos` (PG).

### C11 — Paginación estable

- **CUÁNDO:** se solicitan páginas distintas para un periodo con más filas que `tamano`.
- **ENTONCES:** cada grupo limita solo `registros`, mantiene orden determinista por fecha e id y
  conserva `totalRegistros` y agregados del periodo. `tamano` fuera de 1..200 y `pagina < 0` se
  rechazan con 400.
- **Verificación:** `agregadosNoCambianAlPaginar` y `paginacionInvalidaSeRechaza` (PG).

### C12 — Snapshot único

- **CUÁNDO:** se inserta una transacción concurrentemente después de leer órdenes y antes de leer
  transacciones dentro de una petición.
- **ENTONCES:** la autorización y resolución de cuenta del comisionista forman parte del mismo
  snapshot; una relación terminada antes del snapshot rechaza el acceso y una terminación posterior
  no produce resultados parciales ni cambia el alcance a mitad del reporte.
- **Verificación:** `lecturaConcurrenteConservaUnSnapshot` y
  `terminacionConcurrenteDeRelacionNoMezclaAutorizacionYDatos` (PG).
