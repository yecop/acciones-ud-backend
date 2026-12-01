# SCRUM-49 — verificación independiente

Revisión del diff y criterios posterior a la implementación. No se modificó código durante esta
fase.

## Checklist

| Criterio | Estado | Evidencia / razón |
|---|---|---|
| C1 — Acceso por perfil y propiedad | PENDING | Test `reportesRespetanRolYAlcanceDeCuenta`; PostgreSQL no disponible localmente. |
| C2 — Contrato bajo demanda JSON | PENDING | Test `reporteJSONContieneGruposYAgregados`; PostgreSQL no disponible localmente. |
| C3 — Totales concuerdan con fuente | PENDING | Tests de agregados, snapshot y paginación; PostgreSQL no disponible localmente. |
| C4 — Límites y zona de periodo | PENDING | Test `periodoUTCIncluyeDesdeYExcluyeHasta`; PostgreSQL no disponible localmente. |
| C5 — Periodo vacío y validación | PENDING | Tests `periodoVacioDevuelveCeros` y `parametrosPeriodoInvalidosSeRechazan`; PostgreSQL no disponible localmente. |
| C6 — Movimientos realizados | PENDING | Tests de estados y fecha efectiva; PostgreSQL no disponible localmente. |
| C7 — Transacciones simuladas | PENDING | Test `transaccionesSimuladasSeIncluyenSinComisionInventada`; PostgreSQL no disponible localmente. |
| C8 — P&L realizado con comisión | PENDING | Tests de fees, inventarios separados y ventas parciales; PostgreSQL no disponible localmente. |
| C9 — Comisionista no ve comisiones ajenas | PENDING | Test `comisionistaSoloVeSusClientesYComisiones`; PostgreSQL no disponible localmente. |
| C10 — Lectura fresca y segura | PENDING | Tests de consulta posterior y error genérico; PostgreSQL no disponible localmente. |
| C11 — Paginación estable | PENDING | Tests de agregados por página y parámetros inválidos; PostgreSQL no disponible localmente. |
| C12 — Snapshot único | PENDING | Tests de inserción y terminación concurrente; PostgreSQL no disponible localmente. |

La suite general terminó correctamente: `./mvnw -B clean verify` → **697 tests, 0 fallos, 0
errores, 141 omitidos**. Los 19 tests PostgreSQL de SCRUM-49 están omitidos por falta de Docker;
por ello ningún criterio dependiente de PostgreSQL se marca PASS. La verificación CI del PR debe
ejecutar esos 19 tests con `Skipped: 0` antes de aprobar.

## Riesgos residuales

- No se verificó runtime de roles, aislamiento de cuenta, precisión de consultas, límites UTC,
  consistencia transaccional ni concurrencia porque las pruebas PostgreSQL quedaron omitidas.
- El costo promedio usa escala 8 con `HALF_UP`; hay una prueba de ventas parciales fraccionarias,
  pero no una prueba de secuencias largas que mida acumulación de redondeo.
- La prueba debe confirmarse en CI con PostgreSQL accesible; un `BUILD SUCCESS` local con tests
  omitidos no es aceptación funcional.
