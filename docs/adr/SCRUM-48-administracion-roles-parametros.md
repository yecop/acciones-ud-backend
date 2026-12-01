# ADR — SCRUM-48: administración de roles, certificaciones y parámetros

**Estado:** IMPLEMENTADO (correcciones de revisión aplicadas; pendiente de aprobación del PR).

**Responsable:** guayaba-dev

**Rama:** `feature/SCRUM-48-administracion-roles-parametros`, actualizada con `origin/main`
(`fb9b3a5`, SCRUM-55 / PR #23).

**Dependencias:** SCRUM-47 (patrón de administración y auditoría), SCRUM-54 y SCRUM-55 ya están
integradas en `main`; esta rama incluye la actualización hasta el merge de #23 (`fb9b3a5`).

**Referencia del plan:** SCRUM-48.

## Contexto

El catálogo `rol` existe desde V1 y se siembra en V6 (`INVERSIONISTA`, `COMISIONISTA`, `ADMIN`,
`LEGAL`, `JUNTA_DIRECTIVA`), pero no hay ningún caso de uso que cambie `usuario.rol_id`:
`UsuarioRepositoryPort` solo busca, registra altas y lista pendientes
(`auth/application/port/out/UsuarioRepositoryPort.java`). La tabla `comisionista` (V14) existe y
`AccesoComisionistaJdbcAdapter` ya valida certificación vigente, pero tampoco hay forma de
aprobar o actualizar una certificación desde la aplicación; solo los tests escriben SQL directo.
`parametro_sistema` (V5) se siembra en V6 y se lee con una caché de 30 s en
`ParametrosSistemaJdbcAdapter`, sin escritura desde la aplicación.

`SecurityConfig` ya exige `hasRole("ADMIN")` para `/api/v1/admin/**`, y SCRUM-47 dejó el patrón
`Controlador → UseCase → servicio POJO con TransaccionPort + RegistradorAuditoria → puerto JDBC`
con adaptador en memoria para el perfil `test`.

## Decisión

| ID | Decisión | Justificación |
|---|---|---|
| D1 | Módulo nuevo `administracion` con dominio puro (`Rol`, `UsuarioAdministrado`, `CertificacionComisionista`, `ParametroSistema`), puerto `AdministracionRepositoryPort` y servicio `AdministracionService`. | Respeta la arquitectura hexagonal existente y concentra las tres administraciones en un solo caso de uso verificable. |
| D2 | La BD es la fuente de verdad: `AdministracionJdbcAdapter` (`@Profile("!test")`) lee y escribe directamente `usuario`, `rol`, `comisionista` y `parametro_sistema`; no hay caché propia. | Las consultas posteriores ven el cambio confirmado. |
| D3 | `AdministracionEnMemoriaAdapter` (`@Profile("test")`) replica las semillas de V6 y permite registrar usuarios desde las pruebas. | El perfil `test` arranca sin base de datos y los tests MockMvc verifican el contrato. |
| D4 | Sin migración nueva: se usan V1, V3, V5, V6 y V14 tal cual. | No introduce cambios al historial Flyway ni colisiona con migraciones ya integradas. |
| D5 | Solo `ADMIN`: todas las rutas viven bajo `/api/v1/admin/**` y repiten `@PreAuthorize("hasRole('ADMIN')")` por método. | Doble barrera, igual que SCRUM-47. |
| D6 | Cambio de rol: dentro de la transacción se leen el usuario y el destino, se valida que el usuario esté `ACTIVO`, que no sea el propio actor y, al retirar `ADMIN`, se bloquean con `SELECT ... FOR UPDATE` todas las filas de administradores activos antes de contarlos. Asignar `COMISIONISTA` requiere certificación vigente. | Serializa retiros simultáneos de rol `ADMIN` y conserva al menos un administrador. |
| D7 | Al retirar `COMISIONISTA` se desactiva (`activo=false`) su certificación en la misma transacción. | `AccesoComisionistaJdbcAdapter` deja de conceder acceso de inmediato sin borrar histórico. |
| D8 | La certificación es un upsert por `usuario_id`; la licencia es única (comprobación case-insensitive y traducción de `DuplicateKeyException` a `409 LICENCIA_COMISIONISTA_DUPLICADA`). | Idempotencia y mensaje estable ante carreras. |
| D9 | Una certificación solo se activa si ya inició y no está vencida hoy; `certificado_hasta >= certificado_desde`. | Coherencia con la validación de vigencia que ya hace el módulo `comisionistas`. |
| D10 | Parámetros: se actualiza `valor` y, si llega, `descripcion`. Los parámetros `comision.*` deben ser numéricos, entre 0 y 100 y con máximo dos decimales; se normalizan a dos decimales. | Protege el cálculo de comisiones de valores imposibles. |
| D11 | Tras actualizar un parámetro se emite `AvisoCambioParametrosPort`; `AvisoCambioParametrosTrasCommitAdapter` registra la invalidación de `ParametrosPort` en `afterCommit` y no invalida en rollback. | Una lectura concurrente no puede volver a almacenar el valor anterior entre la invalidación y el commit. |
| D12 | Cada cambio exitoso y su auditoría (`ROL_USUARIO_ACTUALIZADO`, `CERTIFICACION_COMISIONISTA_ACTUALIZADA`, `PARAMETRO_SISTEMA_ACTUALIZADO`) ocurren dentro de `TransaccionPort`, con actor del `sub` del JWT y `traceId` de la solicitud. | Atomicidad y trazabilidad; repetir el mismo valor no genera auditoría falsa. |

## Contrato

### Puertos

- `administracion.application.port.in.AdministrarRolesUseCase`: `listarRoles()`,
  `cambiarRol(usuarioId, solicitud, actorId)`.
- `administracion.application.port.in.AdministrarCertificacionesUseCase`:
  `listarComisionistas()`, `aprobar(usuarioId, solicitud, actorId)`.
- `administracion.application.port.in.AdministrarParametrosUseCase`: `listar()`,
  `actualizar(clave, solicitud, actorId)`.
- `administracion.domain.port.out.AdministracionRepositoryPort`: lectura/escritura de roles,
  usuario, certificaciones y parámetros.
- `shared.application.port.out.AvisoCambioParametrosPort`: aviso de parámetro actualizado.
- `ordenes.infrastructure.adapter.out.parametros.AvisoCambioParametrosTrasCommitAdapter`: adapta el aviso
  a una invalidación después del commit.

### Endpoints (todos rol `ADMIN`)

| Método | Ruta | Cuerpo | Efecto |
|---|---|---|---|
| `GET` | `/api/v1/admin/roles` | — | Catálogo de roles. |
| `PUT` | `/api/v1/admin/usuarios/{usuarioId}/rol` | `rol` | Actualiza `usuario.rol_id`; puede desactivar certificación al retirar `COMISIONISTA`. |
| `GET` | `/api/v1/admin/comisionistas` | — | Certificaciones registradas. |
| `PUT` | `/api/v1/admin/comisionistas/{usuarioId}/certificacion` | `numeroLicencia`, `entidadCertificadora`, `certificadoDesde`, `certificadoHasta?`, `activo` | Upsert en `comisionista`. |
| `GET` | `/api/v1/admin/parametros` | — | Parámetros de negocio. |
| `PUT` | `/api/v1/admin/parametros/{clave}` | `valor`, `descripcion?` | Actualiza `parametro_sistema` e invalida la caché. |

### Códigos de error

| HTTP | Código | Cuándo |
|---|---|---|
| 400 | `VALIDACION_FALLIDA` | Rol inexistente, usuario no `ACTIVO`, certificación no vigente, fechas o porcentajes inválidos. |
| 401 | `NO_AUTENTICADO` | Sin credenciales. |
| 403 | `ACCESO_DENEGADO` | JWT sin rol `ADMIN`. |
| 404 | `USUARIO_NO_ENCONTRADO` / `PARAMETRO_SISTEMA_NO_ENCONTRADO` | Recurso inexistente. |
| 409 | `CAMBIO_ROL_PROPIO` / `ULTIMO_ADMINISTRADOR` / `LICENCIA_COMISIONISTA_DUPLICADA` | Conflicto de negocio. |

## Riesgos y bloqueos

| ID | Estado | Descripción | Salida |
|---|---|---|---|
| B1 | MITIGADO | No había puerto de escritura de rol ni de certificación. | Nuevo `AdministracionRepositoryPort` con adaptadores JDBC y en memoria. |
| B2 | RESUELTO | La caché de `ParametrosPort` ocultaba cambios hasta 30 s o podía recachear el valor viejo antes del commit. | D11: invalidación en `afterCommit`; tests de commit/rollback y lectura PostgreSQL posterior. |
| B3 | MITIGADO | La licencia única podía fallar por carrera entre comprobación e INSERT. | D8: `ON CONFLICT` y traducción de `DuplicateKeyException`. |
| B4 | EVITADO | Una migración nueva chocaría con V19/V20 de #22/#23. | D4: sin migración. |
| B5 | MITIGADO | El perfil `test` no tiene BD. | D3: semillas en memoria y registro de usuarios para pruebas. |

## Revisión adversarial (ronda 1, pre-implementación)

| ID | Sev. | Hallazgo | Corrección aplicada |
|---|---|---|---|
| A1 | CRÍTICO | Un `ADMIN` podía cambiarse su propio rol y quedarse sin acceso. | `CambioRolPropioException` (409) y prueba `cambioRolPropioSeRechaza`. |
| A2 | CRÍTICO | Dos cambios simultáneos podían retirar el rol de los dos últimos `ADMIN` porque el conteo estaba fuera de la transacción y sin bloqueo. | D6: dentro de la transacción, bloqueo ordenado de las filas `ADMIN` activas con `FOR UPDATE` antes del conteo; `retirosConcurrentesDeLosDosUltimosAdministradoresConservanUno` (PG). |
| A3 | MAYOR | Retirar `COMISIONISTA` dejaba la certificación activa y el acceso a clientes seguía vigente. | D7: desactivación en la misma transacción; prueba `retirarComisionistaDesactivaCertificacion`. |
| A4 | MAYOR | Asignar `COMISIONISTA` solo comprobaba que existiera fila, no que estuviera vigente. | D6: `habilitadoEn(hoy)`; prueba `certificacionNoVigenteNoPermiteAsignarComisionista`. |
| A5 | MAYOR | Invalidar antes del commit permitía que una lectura concurrente recacheara el valor anterior. | D11: invalidación `afterCommit`; `invalidaDespuesDelCommit` y `noInvalidaSiLaTransaccionHaceRollback` (U), más prueba PG de lectura posterior. |
| A6 | MAYOR | Los dos adaptadores podían coincidir en el contexto. | Perfiles complementarios `!test`/`test`; pruebas de instancia en CTX y PG. |
| A7 | MENOR | Repetir el mismo rol o valor generaba auditoría sin escritura real. | Salida temprana sin auditar; pruebas `mismoRolNoAudita` y `parametroSinCambiosNoAudita`. |
| A8 | MENOR | Los test PG podían contaminar semillas. | Se restauran parámetros y se borran solo usuarios/certificaciones creados; auditoría se consulta por `traceId` único. |
| A9 | MENOR | Un JWT conserva el rol que llevaba al emitirse incluso si el usuario pierde `ADMIN`. | Riesgo residual documentado: los tokens de acceso duran 900 s; la revocación del rol puede tardar hasta 15 minutos. Los accesos de comisionista se revocan al desactivar la certificación, que se vuelve a validar por petición. |

## Riesgo residual de autorización por JWT

El rol se valida desde la reclamación del JWT. Si un administrador pierde el rol `ADMIN`, un token
emitido antes del cambio puede conservar ese permiso hasta su expiración. La duración configurada
por defecto es 900 segundos (`AUTH_ACCESS_TTL_SEGUNDOS`); el riesgo máximo por defecto es de 15
minutos. Este cambio no introduce una lista de revocación ni consulta el rol en la base de datos en
cada petición. La certificación de `COMISIONISTA` sí se desactiva en la misma transacción y su
vigencia se consulta por petición.

## Verificación local

La verificación del diff corregido se registra en el PR #28; el guard de CI exige que
`AdministracionPostgresIntegrationTest` se ejecute con Docker.
