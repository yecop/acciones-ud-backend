# SCRUM-49 — Matriz criterio → test

| Criterio | Test ejecutable | Datos/acción | Resultado comprobado | Tipo |
|---|---|---|---|---|
| C1 | `reportesRespetanRolYAlcanceDeCuenta` | Dos inversionistas, dos comisionistas, relación activa/finalizada; llamar con JWT de cada rol | INV solo propia cuenta; COM activa solo del cliente autorizado; 403 por rol no admitido; 404 relación ajena/finalizada | PG |
| C1 | `comisionistaVeMovimientosAnterioresAlInicioDeLaRelacion` | Relación vigente con `asignada_en` posterior al depósito consultado | El comisionista autorizado ve el movimiento histórico del portafolio completo | PG |
| C2 | `reporteJSONContieneGruposYAgregados` | GET ambas rutas con ventana válida | 200 JSON, todos los campos/grupos y los campos exactos de `resumenPorDia`; agregados de periodo y registros paginados | PG |
| C3 | `totalesCoincidenConLasFilasFuente` | Fixtures de órdenes, transacciones, comisión y movimientos; comparar con SELECTs fuente independientes | Conteos, volúmenes brutos separados real/simulado, montos y desglose coinciden; joins no multiplican | PG |
| C3, C11 | `agregadosNoCambianAlPaginar` | Solicitar páginas 0 y 1 | Filas distintas en orden estable; agregados de todo el periodo idénticos | PG |
| C3, C12 | `lecturaConcurrenteConservaUnSnapshot` | Insert concurrente después de la primera familia consultada, antes de la siguiente | La respuesta completa contiene solo datos del snapshot anterior | PG |
| C1, C12 | `terminacionConcurrenteDeRelacionNoMezclaAutorizacionYDatos` | COM autorizado; terminar relación concurrentemente después de resolverla dentro del snapshot y antes de leer transacciones | Respuesta refleja el snapshot coherente autorizado; si la terminación precede al snapshot, 404 sin datos | PG |
| C4 | `periodoUTCIncluyeDesdeYExcluyeHasta` | Filas en `desde`, en `hasta` y en el mismo instante expresado con offset `-05:00` | Incluye solo `desde`; excluye `hasta`; offsets normalizados a UTC | PG |
| C5 | `periodoVacioDevuelveCeros` | Ventana sin filas y rango de longitud cero | Colecciones vacías, mapas vacíos, agregados `0.00` | PG |
| C5 | `parametrosPeriodoInvalidosSeRechazan` | `desde > hasta`, fecha malformada y parámetro ausente | HTTP 400 `VALIDACION_FALLIDA`; no se consultan las fuentes | PG |
| C6 | `movimientosSoloSumanCompletados` | DEPOSITO y RETIRO completados por el mismo monto, RESERVA completada, más movimientos no completados de otros estados | Conteos por estado completos; neto DEPOSITO menos RETIRO es cero y RESERVA no infla el flujo | PG |
| C6 | `movimientoNoCompletadoUsaFechaDeCreacion` | Movimiento fallido creado antes de `hasta` con `completado_en` después de `hasta` | Se incluye según `creado_en`, no por `completado_en`; no suma monto completado | PG |
| C7 | `transaccionesSimuladasSeIncluyenSinComisionInventada` | Una simulada y una real, con comisión solo en la real | Dos transacciones; flag y sumas separadas; comisión simulada cero/ausente | PG |
| C8 | `pnlRealizadoUsaCostoPromedioIncluyendoComision` | Compras sucesivas con fees, venta parcial en periodo, fee liquidado tras `hasta` y otra venta en el límite excluido | P&L de ventas interiores = venta bruta − fee venta − costo promedio asignado con fees de compra; fee histórico por ejecución; límite `hasta` excluido; escala 2 | PG |
| C8 | `pnlSeparaInventarioRealYSimuladoYConservaFeeHistorica` | Compras real y simulada del mismo ticker a costos distintos; fee de compra real liquidado después | Inventarios aislados, fee incluido en P&L real histórico y separado del simulado | PG |
| C8 | `pnlVentasParcialesConservaPrecisionDelCostoPromedio` | Compra de tres unidades a 0.3350 y dos ventas parciales a 0.3500 | No se redondea el costo del inventario remanente entre ventas; P&L suma dos ventas a 0.02 = 0.04 | PG |
| C9 | `comisionistaSoloVeSusClientesYComisiones` | Dos clientes y dos comisionistas con órdenes/comisiones cruzadas | Respuesta restringida al cliente autorizado, no incluye otras identidades o importes | PG |
| C10 | `consultaPosteriorVeNuevosRegistros` | Consultar, insertar fila fuente confirmada, volver a consultar | Segundo JSON incluye la fila y actualiza agregados; no cache | PG |
| C10 | `clienteAjenoNoFiltraDatosNiDetallesInternos` | `clienteId` ajeno/inexistente; capturar cuerpo de error | 404 genérico sin datos de cuenta, query, SQL o secretos | PG |
| C11 | `paginacionInvalidaSeRechaza` | `pagina=-1`, `tamano=0` y `tamano=201` | HTTP 400 `VALIDACION_FALLIDA` | PG |
| Criterio de CI | Guard de suites PostgreSQL | Ejecutar workflow CI | `ReportesPostgresIntegrationTest` queda en lista obligatoria y `skipped=0` | CI |

La suite PostgreSQL debe usar `PostgresSpringSupport`, aislar fixtures por UUID, limpiar solamente
filas propias y verificar el guard de CI. La suite no usa proveedores externos, red pública ni
credenciales reales.
