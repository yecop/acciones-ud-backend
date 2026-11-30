# ADR — SCRUM-47: gestionar horarios y restricciones desde la aplicación

**Estado:** IMPLEMENTADO (revisiones adversariales de pre-implementación y diff final completas; pendiente de PR).

**Responsable:** guayaba-dev

**Rama:** `feature/SCRUM-47-horarios-restricciones`, limpia desde `origin/main` (`500e796`).

**Dependencias:** la issue dice «Depende de:  y el puerto de catálogo existente» (número vacío).
Se implementa de forma independiente sobre `main`, reutilizando `MercadoCatalogoPort`. No se
fusionan ni modifican PR #24 (SCRUM-43), #25 (SCRUM-44) ni #26 (SCRUM-45).

**Referencia del plan:** SCRUM-47.

## Contexto

`MercadoCatalogoAdapter` construye hoy los cinco mercados con horarios y zonas IANA escritos en
código (`.../adapter/out/catalogo/MercadoCatalogoAdapter.java:35-53`) y lee los feriados de
`application.yml:168-188` (`:60-72` del adaptador). Sin embargo, V2 ya declara que `mercado` es la
fuente de verdad de los horarios (`V2__mercados_acciones.sql:1-2`), y V14 crea
`feriado_mercado` y `restriccion_mercado` con ventanas `inicia_en`/`termina_en` y flags `activa`
(`V14__persistencia_funcionalidades_pendientes.sql:169-188`); V15 solo siembra los feriados
(`V15__semillas_persistencia_scrum32.sql:14-25`). No existe hoy ningún endpoint ni caso de uso que
escriba esas tablas, y `restriccion_mercado` no influye en `Mercado.evaluarEstado`.

`SecurityConfig` ya protege `/api/v1/admin/**` con `hasRole("ADMIN")` y el rol sembrado es
`ADMIN` (`V6__seed_catalogos.sql:1-4`). Existe `TransaccionPort`, `RegistradorAuditoria` y
`ValidacionException` para construir el caso de uso sin acoplamiento a Spring.

## Decisión

| ID | Decisión | Justificación |
|---|---|---|
| D1 | La BD es la fuente de verdad: un `MercadoCatalogoJdbcAdapter` implementa `MercadoCatalogoPort` leyendo `mercado`, `feriado_mercado` y `restriccion_mercado` en **cada llamada**. | Cumple el criterio 1 sin migración ni caché. |
| D2 | El catálogo hardcoded lleva `@Profile("test")`; el adaptador JDBC lleva `@Profile("!test")`. Nunca hay dos beans `MercadoCatalogoPort`. | Los tests sin BD siguen deterministas; la aplicación real lee BD; el contexto arranca en ambos perfiles. |
| D3 | No se introduce caché de catálogo. | «Consultas posteriores» ven el cambio sin necesitar invalidación; la caché actual es solo de cotizaciones. |
| D4 | Sin migración nueva. Se usan V2, V14 y V15 tal cual. | V16/V17/V18 están disputadas por #24/#25/#26; evitar `out-of-order`. |
| D5 | Dominio puro: nuevo `RestriccionMercado` (ventana UTC semiabierta `[inicia_en, termina_en)`) y `Mercado` acepta opcionalmente una lista. `evaluarEstado` filtra por `Instant`, lista las vigentes, fuerza `CERRADO` **incluso si un proveedor reporta apertura**, no añade `ESTADO_REPORTADO` mientras haya una vigente, y anuncia `proximaApertura=termina_en` si tiene fin o `Optional.empty()` si no. | Una decisión administrativa prevalece sobre el proveedor; las consultas posteriores ven el efecto y no anuncian una apertura dentro de la restricción. |
| D6 | Los días hábiles siguen siendo L–V (`conDiasHabilesEstandar`); no se crea `mercado_horario` en esta historia. | «Editar horarios» = la ventana única ya existente en `mercado`; evitar una migración innecesaria. |
| D7 | Operaciones admin REST en `/api/v1/admin/mercados/{codigo}/...` con `@PreAuthorize("hasRole('ADMIN')")` en cada método; el controlador **no** lleva `@Profile`. `SecurityConfig` ya exige `ADMIN` para `/api/v1/admin/**`; `/api/v1/mercados/**` sigue público solo para consultas. | Doble barrera sin copiar el error de `AdminAltasController` (que no tiene `@PreAuthorize` y está excluido en `test`). |
| D8 | `ConfiguracionMercadoService` valida zonas del conjunto IANA de `ZoneId.getAvailableZoneIds()`, rangos, fechas, instantes y longitudes (200/120), y traduce `DateTimeException`/`DateTimeParseException`/`IllegalArgumentException` a `ValidacionException("campo", ...)`. | Evita 500 por zonas inválidas y cumple los criterios 3 y 15. |
| D9 | Toda escritura ocurre dentro de `TransaccionPort` y genera una fila de auditoría (`HORARIO_MERCADO_ACTUALIZADO`, `FERIADO_MERCADO_ALTA`, `FERIADO_MERCADO_BAJA`, `RESTRICCION_MERCADO_ALTA`, `RESTRICCION_MERCADO_BAJA`). | Atomicidad y trazabilidad con el mismo patrón de SCRUM-33/45. |
| D10 | Feriado: `INSERT ... ON CONFLICT (mercado_id, fecha) DO UPDATE SET descripcion`. Restricción: `INSERT` con `activa=TRUE`; la baja es `UPDATE activa=FALSE`. Crear otra restricción **no** desactiva la anterior: la baja es explícita. La respuesta del alta incluye el `id` generado para poder invocar la baja. | Idempotencia, histórico y API utilizable. |
| D11 | El actor de auditoría se toma del `sub` del JWT si el `principal` es `Jwt`; con `.roles("ADMIN")` queda `NULL` (columna nullable). `creada_por_id` se deja **`NULL` siempre** porque tiene FK a `usuario`. | No obliga a emitir JWT en tests y evita violar la FK. |
| D12 | En el perfil `test`, el propio `MercadoCatalogoAdapter` implementa también la escritura en memoria para que los tests MockMvc puedan ver el cambio. | Un solo bean por puerto en cada perfil; sin ambigüedad de inyección. |
| D13 | Sin eventos nuevos, sin movimientos de fondos, sin cambios en `application.yml` y sin tocar SCRUM-43/44/45/52. | Alcance acotado a la descripción. |

## Contrato

### Puertos

- `mercado.domain.port.out.ConfiguracionMercadoRepositoryPort` (salida):
  `actualizarHorario`, `agregarFeriado`, `eliminarFeriado`, `agregarRestriccion`, `desactivarRestriccion`.
- `mercado.application.port.in.GestionarConfiguracionMercadoUseCase` (entrada): los mismos
  métodos con DTOs de dominio/application y `actorId`.

### Endpoints

| Método | Ruta | Cuerpo | Efecto |
|---|---|---|---|
| `PUT` | `/api/v1/admin/mercados/{codigo}/horario` | `zonaHoraria`, `horaApertura`, `horaCierre` | Actualiza `mercado`. |
| `POST` | `/api/v1/admin/mercados/{codigo}/feriados` | `fecha`, `descripcion` | Upsert en `feriado_mercado`. |
| `DELETE` | `/api/v1/admin/mercados/{codigo}/feriados/{fecha}` | — | Borra el feriado. |
| `POST` | `/api/v1/admin/mercados/{codigo}/restricciones` | `motivo`, `iniciaEn`, `terminaEn?` | Alta activa en `restriccion_mercado`. |
| `DELETE` | `/api/v1/admin/mercados/{codigo}/restricciones/{id}` | — | Desactiva (`activa=FALSE`). |

Las consultas públicas existentes (`GET /api/v1/mercados`, `GET /api/v1/mercados/{codigo}/estado`)
no cambian de contrato; pasan a reflejar lo que haya en BD.

## Riesgos y bloqueos

| ID | Estado | Descripción | Salida |
|---|---|---|---|
| B1 | RESUELTO | Dependencia «Depende de:  y el puerto de catálogo existente» incompleta. | Base `origin/main`, sin tocar PRs abiertos. |
| B2 | EVITADO | Saltos de versión Flyway en ramas vecinas. | No se añade migración; el cambio usa tablas ya presentes en V2/V14/V15. |
| B3 | MITIGADO | El perfil `dev` usa JDBC y los tests PG arrancan el contexto completo. | La suite PG nueva valida el wiring y la lectura real en CI (local se omite sin Docker); el guard de CI la exige. |
| B4 | MITIGADO | Los tests con perfil `test` no pueden ver el adaptador JDBC. | El adaptador en memoria del perfil `test` mantiene las cinco plazas y sus feriados; el guard de CI exige la suite PG. |

## Revisión adversarial (ronda 1, pre-implementación)

| ID | Sev. | Hallazgo | Corrección aplicada al diseño |
|---|---|---|---|
| A1 | CRÍTICO | Un proveedor con `abierto=true` anulaba la restricción porque `Mercado.java:110` daba prioridad al override; `proximaApertura` podía caer dentro de la ventana. | D5: la restricción gana sobre el override; `ESTADO_REPORTADO` solo si no hay vigente; `proximaApertura` = fin de ventana o vacío. Tests `restriccionVigenteCierraElMercadoConOverrideDelProveedor` y `restriccionSinFinNoAnunciaApertura`. |
| A2 | MAYOR | `AdminAltasController` no tiene `@PreAuthorize` y está excluido en `test`: copiarlo daría 404 en los tests. | D7: controlador sin `@Profile`, bajo `/api/v1/admin/**`, con `@PreAuthorize` en cada método. |
| A3 | MAYOR | C19 pedía 403 para usuario sin autenticar, pero `SecurityErrorHandler` responde 401 `NO_AUTENTICADO`. | C19 distingue 401 (sin credenciales), 403 (`INVERSIONISTA`) y 200 (`ADMIN`). |
| A4 | MAYOR | `CodigoMercado.desde` lanza `IllegalArgumentException`, no `MercadoNoEncontradoException`. | D8 y C18: el caso de uso envuelve el error; el controlador REST mapea a 404. |
| A5 | MAYOR | El perfil del adaptador JDBC no estaba especificado: riesgo de bean duplicado o contexto sin `JdbcTemplate`. | D2: `@Profile("!test")` en JDBC y `@Profile("test")` en el hardcoded. |
| A6 | MAYOR | `configuracionMercadoUsaAdaptadorJdbc` estaba mal etiquetado como CTX y leería `localhost`. | Pasó a PG con `@ActiveProfiles("dev")` y `PostgresSpringSupport`; etiquetas unificadas. |
| A7 | MAYOR | Modificar semillas y no restaurarlas podía romper `MigracionesIntegrationTest` (5 mercados, 6 feriados). | La suite PG guarda y restaura horarios/descripciones, borra solo sus UUID y consulta auditoría por `trace_id` único. |
| A8 | MAYOR | `creada_por_id` tiene FK a `usuario`; el `sub` del JWT de un test puede no existir. | D11: `creada_por_id=NULL`; el actor solo va a auditoría. |
| A9 | MENOR | La ventana `Instant` no definía su relación con IANA/DST; el id de la restricción no se podía conocer; faltaban longitudes y reloj fijo en C24. | D5/D8/D10: ventana UTC semiabierta comparada con `Instant`, validación de longitudes, `id` en la respuesta y reloj fijo en la suite PG. |

## Revisión adversarial (ronda 2, sobre el diff final)

| ID | Sev. | Hallazgo | Corrección aplicada |
|---|---|---|---|
| R1 | CRÍTICO | `SQL_MERCADOS + " WHERE codigo = ?"` dejaba `ORDER BY id WHERE ...`: SQL inválido en PostgreSQL; rompía `buscarPorCodigo`, las escrituras admin y la suite PG. | Consulta separada `SQL_MERCADO_POR_CODIGO` con `WHERE` antes de `ORDER BY`. |
| R2 | MAYOR | Con restricciones solapadas se anunciaba el fin más cercano, aunque otra sigue vigente. | `proximaAperturaFin` usa el fin más tardío; si alguna no tiene fin, no hay próxima apertura. Tests de solapamiento y sin fin. |
| R3 | MAYOR | Un feriado de BD no bloqueaba un override `abierto=true` del proveedor. | `cierreAdministrativo` incluye feriados y restricciones; suprime `ESTADO_REPORTADO`. Test `feriadoDeLaBdCierra...`. |
| R4 | MAYOR | Las bajas de feriado/restricción no verificaban filas afectadas: 200 y auditoría falsa para ids inexistentes o de otro mercado. | El puerto devuelve `boolean`; el servicio lanza `ConfiguracionMercadoNoEncontradoException` (404) sin auditar; adaptador en memoria conserva el histórico con `activa=FALSE`. Tests U/CTX/PG. |
| R5 | MAYOR | La matriz de tests reclamaba pruebas inexistentes. | Se añadieron las pruebas PG/CTX reales y se corrigieron los nombres de la matriz. |
| R6 | MENOR | ADR seguía en estado PROPUESTA y sin changelog de ronda 2. | Estado IMPLEMENTADO y esta sección. |
| R7 | MENOR | `HH:mm` aceptaba segundos y los textos no se normalizaban. | Formato estricto, `strip()` y longitud sobre el valor normalizado. |
| R8 | MENOR | `tiempoRestanteSesion` ignoraba cierres administrativos. | Deriva de `evaluarEstado`; test adjunto. |

Verificación local: `SPRING_PROFILES_ACTIVE=test ./mvnw -B clean verify` → 455 tests, 0 fallos, 71 omitidos (PG sin Docker). El guard de CI verifica que la suite PG se ejecuta con Docker.
