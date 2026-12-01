# SCRUM-48 — Matriz criterio → test

| Criterio | Test | Entrada | Resultado esperado | Tipo |
|---|---|---|---|---|
| C1 | `administracionUsaAdaptadorJdbc` | Contexto `dev` con BD (`PostgresSpringSupport`) | `AdministracionRepositoryPort` es `AdministracionJdbcAdapter` | PG |
| C2 | `administracionUsaAdaptadorEnMemoria` | Contexto `test` sin BD | El puerto es `AdministracionEnMemoriaAdapter`; contexto arranca | CTX |
| C2, C1 | `administracionUsaAdaptadorJdbc` | Contexto `dev` con BD | El puerto es `AdministracionJdbcAdapter` | PG |
| C3 | `cambiarRolSePersisteYAuditaConActorYTraceId` | GET `/roles` con JWT admin | 200 con el rol `LEGAL` presente | CTX |
| C4 | `cambiarRolPersisteYAudita` | Cambio `INVERSIONISTA` → `LEGAL` | Repositorio con `LEGAL` y auditoría | U |
| C4 | `cambioDeRolPersisteYLaAuditoriaGuardaActorYTraceId` | PUT + SELECT `usuario.rol_id` | `rol_id = 4`, consulta posterior ve `LEGAL` | PG |
| C5 | `todosLosEndpointsExigenRolAdmin` | Seis rutas sin credenciales y con `INVERSIONISTA` | 401 `NO_AUTENTICADO` / 403 `ACCESO_DENEGADO` | CTX |
| C6 | `rolInexistenteSeRechaza` | `SUPERADMIN` | `ValidacionException` campo `rol`; sin escritura | U |
| C6 | `rolInexistenteDevuelve400` | PUT con rol inexistente | 400 `VALIDACION_FALLIDA` | CTX |
| C7 | `usuarioInexistenteSeRechaza` | UUID desconocido | `UsuarioNoEncontradoException` | U |
| C7 | `usuarioInexistenteDevuelve404` | PUT con UUID desconocido | 404 `USUARIO_NO_ENCONTRADO` | CTX |
| C8 | `cambioRolPropioSeRechaza` | `actorId == usuarioId` | `CambioRolPropioException` | U |
| C8 | `cambiarRolPropioDevuelve409` | JWT cuyo `sub` es el usuario destino | 409 `CAMBIO_ROL_PROPIO` | CTX |
| C9 | `ultimoAdministradorSeRechaza` | Único `ADMIN` activo | `UltimoAdministradorException` | U |
| C9 | `dejarSinAdministradoresDevuelve409` | Único `ADMIN` en memoria | 409 `ULTIMO_ADMINISTRADOR` | CTX |
| C9 | `retirosConcurrentesDeLosDosUltimosAdministradoresConservanUno` | Dos transacciones intentan degradar los dos últimos `ADMIN` mientras ambas filas están bloqueadas | Una operación cambia el rol; la otra recibe `ULTIMO_ADMINISTRADOR`; queda un `ADMIN` | PG |
| C10 | `usuarioInactivoSeRechaza` | Estado `PENDIENTE_ALTA` | `ValidacionException` campo `usuarioId` | U |
| C11 | `comisionistaSinCertificacionSeRechaza` | Sin fila en `comisionista` | `ValidacionException` campo `rol` | U |
| C11 | `certificacionNoVigenteNoPermiteAsignarComisionista` | Certificación inactiva/vencida | 400 y rol sin cambios | U |
| C11 | `asignarComisionistaExigeCertificacionAprobadaEnBase` | PUT rol antes de certificar | 400; tras certificar, 200 y `rol_id = 2` | PG |
| C12 | `retirarComisionistaDesactivaCertificacion` | `COMISIONISTA` → `LEGAL` | `activo = false` y auditoría con `certificacionDesactivada=true` | U |
| C13 | `certificacionSeApruebaYApareceEnLaLista` | PUT certificación válida | 200 y aparece en `GET /comisionistas`; auditoría | CTX |
| C13, C11 | `asignarComisionistaExigeCertificacionAprobadaEnBase` | Certificación + rol | Fila en `comisionista` y `rol_id = 2` | PG |
| C14 | `licenciaDuplicadaSeRechaza` | Dos usuarios, misma licencia | `LicenciaComisionistaDuplicadaException`; sin auditar | U |
| C14 | `licenciaDuplicadaDevuelve409` | Dos PUT con la misma licencia | 409 `LICENCIA_COMISIONISTA_DUPLICADA` | CTX |
| C14 | `licenciaDuplicadaSeRechazaEnBase` | Dos altas en BD | Una sola fila en `comisionista` | PG |
| C15 | `fechasDeCertificacionInvalidasSeRechazan` | Fin anterior al inicio; activación vencida | `ValidacionException` campo `certificadoHasta` | U |
| C16 | `parametroSeActualizaYAvisa` | `comision.porcentaje = 2.50` | Repositorio, aviso y auditoría | U |
| C16 | `parametroActualizadoSeVeEnLaConsultaPosterior` | PUT + GET `/parametros` | 200 con `valor = 2.50` | CTX |
| C16, C19 | `parametroActualizadoInvalidaLaCacheYSeVeEnLaConsultaPosterior` | Lectura cacheada + PUT + lectura | `ParametrosPort` devuelve `2.50` sin esperar TTL | PG |
| C17 | `valoresDePorcentajeInvalidosSeRechazan` | `"dos"`, `"120"`, `"2.123"` | `ValidacionException` campo `valor` | U |
| C17 | `parametroInvalidoDevuelve400YDesconocido404` | PUT con `120` | 400 `VALIDACION_FALLIDA` | CTX |
| C18 | `parametroInexistenteSeRechaza` | `comision.desconocida` | `ParametroSistemaNoEncontradoException` | U |
| C18 | `parametroInvalidoDevuelve400YDesconocido404` | PUT clave desconocida | 404 `PARAMETRO_SISTEMA_NO_ENCONTRADO` | CTX |
| C19 | `parametroActualizadoInvalidaLaCacheYSeVeEnLaConsultaPosterior` | Cache cargada con `2.00`; PUT `2.50` | Segunda lectura devuelve `2.50` | PG |
| C19 | `invalidaDespuesDelCommit` | Aviso dentro de la transacción local | No invalida antes; invalida después del commit | U |
| C19 | `noInvalidaSiLaTransaccionHaceRollback` | Aviso seguido de excepción antes del commit | Caché sin invalidar | U |
| C20 | `cambiarRolSePersisteYAuditaConActorYTraceId` | PUT con `X-Trace-Id` y `sub` actor | Auditoría con `actorId` y `traceId` | CTX |
| C20 | `cambioDeRolPersisteYLaAuditoriaGuardaActorYTraceId` | PUT + SELECT `auditoria_evento` | `actor_id`, entidad `USUARIO` y `trace_id` | PG |
| C21 | `mismoRolNoAudita`, `parametroSinCambiosNoAudita` | Mismo rol / mismo valor | Sin auditoría ni aviso | U |
| C22 | `HexagonalArchitectureTest` | Arquitectura | 5 reglas en verde | U |
| C23 | `gh pr checks` | CI | `AdministracionPostgresIntegrationTest` ejecutada y job verde | CI |
| C24 | `MigracionesIntegrationTest` + `@AfterEach` de la suite PG | Semillas y filas propias | Semillas de `parametro_sistema` y `usuario` intactas | PG |

## Changelog de la revisión adversarial

- `[A1-CRÍTICO]` Se bloquea el cambio de rol propio para no autobloquear al administrador.
- `[A2-CRÍTICO]` Se exige que quede otro `ADMIN` activo antes de retirar el rol.
- `[A3-MAYOR]` Retirar `COMISIONISTA` desactiva la certificación y revoca el acceso de inmediato.
- `[A4-MAYOR]` Asignar `COMISIONISTA` exige certificación habilitada hoy, no solo existente.
- `[A5-MAYOR]` El cambio de parámetro invalida la caché usada por la simulación de órdenes.
- `[A6-MAYOR]` Adaptadores complementarios por perfil para evitar beans duplicados o ausentes.
- `[A7-MENOR]` Repetir el mismo rol/valor no genera auditoría de una escritura inexistente.
- `[A8-MENOR]` La suite PG restaura solo lo que modifica y consulta auditoría por `traceId` único.
- `[A2-CRÍTICO, revisión PR]` El conteo y bloqueo de todos los `ADMIN` activos ahora ocurren en la
  misma transacción; se prueba la retirada concurrente de los dos últimos.
- `[A5-MAYOR, revisión PR]` La invalidación de caché se aplaza a `afterCommit`; un rollback no
  invalida.
- `[A9-MENOR, revisión PR]` El plazo de vigencia del rol en los JWT (900 s por defecto) queda
  documentado como riesgo residual.

Verificación focalizada local de las correcciones: 20 tests, 0 fallos. La suite PostgreSQL local se
omite sin Docker; el guard de CI exige que se ejecute en el runner.
