# SCRUM-48 — Criterios verificables

Convención: **U** = test unitario, **CTX** = test de contexto/Spring, **PG** = PostgreSQL real,
**ADR** = decisión arquitectónica. La trazabilidad está en `SCRUM-48-tests.md`.

### C1 — La BD es la fuente de verdad [ADR D2]

- **QUÉ:** en perfiles con BD, `AdministracionRepositoryPort` es `AdministracionJdbcAdapter` y
  cada lectura consulta las tablas, sin caché propia.
- **CUÁNDO:** la aplicación arranca con `dev`/producción y hay `JdbcTemplate`.
- **ENTONCES:** roles, usuarios, certificaciones y parámetros reflejan la BD.
- **Verificación:** `administracionUsaAdaptadorJdbc` (PG).

### C2 — El adaptador en memoria solo existe en `test` [ADR D3]

- **QUÉ:** `AdministracionJdbcAdapter` lleva `@Profile("!test")` y
  `AdministracionEnMemoriaAdapter` `@Profile("test")`.
- **CUÁNDO:** arranca cualquier contexto.
- **ENTONCES:** hay un único bean por puerto y el contexto arranca en ambos perfiles.
- **Verificación:** `administracionUsaAdaptadorEnMemoria` (CTX), `administracionUsaAdaptadorJdbc` (PG).

### C3 — Catálogo de roles legible [CA1]

- **QUÉ:** `GET /api/v1/admin/roles` devuelve los cinco roles sembrados.
- **CUÁNDO:** un `ADMIN` consulta.
- **ENTONCES:** 200 con `id` y `nombre`, ordenados por `id`.
- **Verificación:** `cambiarRolSePersisteYAuditaConActorYTraceId` (CTX).

### C4 — Cambio de rol persistente [CA1, CA2]

- **QUÉ:** `PUT /api/v1/admin/usuarios/{id}/rol` actualiza `usuario.rol_id`.
- **CUÁNDO:** el rol existe y el usuario está `ACTIVO`.
- **ENTONCES:** 200 y una consulta posterior ve el rol nuevo.
- **Verificación:** `cambiarRolPersisteYAudita` (U), `cambioDeRolPersisteYLaAuditoriaGuardaActorYTraceId` (PG).

### C5 — Solo administradores [CA3]

- **QUÉ:** las seis rutas `/api/v1/admin/**` exigen `ADMIN`.
- **CUÁNDO:** sin credenciales o con rol `INVERSIONISTA`.
- **ENTONCES:** 401 `NO_AUTENTICADO` o 403 `ACCESO_DENEGADO`; sin escritura.
- **Verificación:** `todosLosEndpointsExigenRolAdmin` (CTX).

### C6 — Rol inexistente rechazado [CA2]

- **QUÉ:** el rol destino debe existir en `rol` (normalizado a mayúsculas).
- **CUÁNDO:** `SUPERADMIN` u otro valor no catalogado.
- **ENTONCES:** `ValidacionException("rol")` → 400 `VALIDACION_FALLIDA`; sin escritura.
- **Verificación:** `rolInexistenteSeRechaza` (U), `rolInexistenteDevuelve400` (CTX).

### C7 — Usuario inexistente [CA2]

- **QUÉ:** el usuario destino debe existir.
- **CUÁNDO:** UUID desconocido.
- **ENTONCES:** 404 `USUARIO_NO_ENCONTRADO`.
- **Verificación:** `usuarioInexistenteSeRechaza` (U), `usuarioInexistenteDevuelve404` (CTX).

### C8 — Sin autobloqueo [ADR D6]

- **QUÉ:** un administrador no puede cambiar su propio rol.
- **CUÁNDO:** `actorId == usuarioId`.
- **ENTONCES:** 409 `CAMBIO_ROL_PROPIO`; el rol no cambia.
- **Verificación:** `cambioRolPropioSeRechaza` (U), `cambiarRolPropioDevuelve409` (CTX).

### C9 — Siempre queda un administrador activo [ADR D6]

- **QUÉ:** al retirar `ADMIN` debe existir otro `ADMIN` activo.
- **CUÁNDO:** el usuario es el único `ADMIN` activo o dos solicitudes simultáneas intentan quitar
  el rol a los dos últimos administradores.
- **ENTONCES:** 409 `ULTIMO_ADMINISTRADOR`; el rol no cambia.
- **Verificación:** `ultimoAdministradorSeRechaza` (U), `dejarSinAdministradoresDevuelve409` (CTX),
  `retirosConcurrentesDeLosDosUltimosAdministradoresConservanUno` (PG).

### C10 — Solo usuarios activos [ADR D6]

- **QUÉ:** el cambio de rol exige `estado_usuario = ACTIVO`.
- **CUÁNDO:** usuario `PENDIENTE_ALTA` u otro estado.
- **ENTONCES:** 400 `VALIDACION_FALLIDA`; sin escritura.
- **Verificación:** `usuarioInactivoSeRechaza` (U).

### C11 — COMISIONISTA exige certificación vigente [ADR D6, D9]

- **QUÉ:** asignar `COMISIONISTA` requiere certificación existente y habilitada hoy.
- **CUÁNDO:** no hay certificación, está inactiva, aún no inicia o está vencida.
- **ENTONCES:** 400 `VALIDACION_FALLIDA`; el rol no cambia.
- **Verificación:** `comisionistaSinCertificacionSeRechaza`, `certificacionNoVigenteNoPermiteAsignarComisionista` (U), `asignarComisionistaExigeCertificacionAprobadaEnBase` (PG).

### C12 — Retirar COMISIONISTA revoca el acceso [ADR D7]

- **QUÉ:** al cambiar de `COMISIONISTA` a otro rol se persiste `comisionista.activo = false`.
- **CUÁNDO:** el usuario tenía certificación activa.
- **ENTONCES:** la certificación queda inactiva y la auditoría lo indica.
- **Verificación:** `retirarComisionistaDesactivaCertificacion` (U).

### C13 — Certificación persistente y auditada [CA1, CA2]

- **QUÉ:** `PUT /api/v1/admin/comisionistas/{id}/certificacion` inserta o actualiza la fila.
- **CUÁNDO:** datos válidos; puede ser alta o actualización.
- **ENTONCES:** 200, fila visible en `GET /api/v1/admin/comisionistas` y auditoría
  `CERTIFICACION_COMISIONISTA_ACTUALIZADA`.
- **Verificación:** `certificacionSeApruebaYApareceEnLaLista` (CTX), `asignarComisionistaExigeCertificacionAprobadaEnBase` (PG).

### C14 — Licencia única [ADR D8]

- **QUÉ:** dos comisionistas no comparten `numero_licencia` (comparación sin distinguir mayúsculas).
- **CUÁNDO:** se intenta repetir una licencia existente.
- **ENTONCES:** 409 `LICENCIA_COMISIONISTA_DUPLICADA`; no se escribe la segunda.
- **Verificación:** `licenciaDuplicadaSeRechaza` (U), `licenciaDuplicadaDevuelve409` (CTX), `licenciaDuplicadaSeRechazaEnBase` (PG).

### C15 — Fechas de certificación coherentes [ADR D9]

- **QUÉ:** `certificado_hasta >= certificado_desde`; activar exige que la vigencia incluya hoy.
- **CUÁNDO:** fechas invertidas o activación de una certificación futura/vencida.
- **ENTONCES:** 400 `VALIDACION_FALLIDA` con el campo correspondiente.
- **Verificación:** `fechasDeCertificacionInvalidasSeRechazan` (U).

### C16 — Parámetros legibles y editables [CA1, CA2]

- **QUÉ:** `GET /api/v1/admin/parametros` lista `parametro_sistema`;
  `PUT /api/v1/admin/parametros/{clave}` actualiza valor y descripción opcional.
- **CUÁNDO:** clave existente y valor válido.
- **ENTONCES:** 200 y la consulta posterior devuelve el valor nuevo.
- **Verificación:** `parametroSeActualizaYAvisa` (U), `parametroActualizadoSeVeEnLaConsultaPosterior` (CTX), `parametroActualizadoInvalidaLaCacheYSeVeEnLaConsultaPosterior` (PG).

### C17 — Porcentajes válidos [ADR D10]

- **QUÉ:** los parámetros `comision.*` son numéricos, entre 0 y 100 y con hasta dos decimales.
- **CUÁNDO:** `"dos"`, `"120"` o `"2.123"`.
- **ENTONCES:** 400 `VALIDACION_FALLIDA`; sin escritura.
- **Verificación:** `valoresDePorcentajeInvalidosSeRechazan` (U), `parametroInvalidoDevuelve400YDesconocido404` (CTX).

### C18 — Parámetro inexistente [CA2]

- **QUÉ:** solo se actualizan claves existentes.
- **CUÁNDO:** clave desconocida.
- **ENTONCES:** 404 `PARAMETRO_SISTEMA_NO_ENCONTRADO`.
- **Verificación:** `parametroInexistenteSeRechaza` (U), `parametroInvalidoDevuelve400YDesconocido404` (CTX).

### C19 — La caché no oculta el cambio [ADR D11]

- **QUÉ:** tras actualizar un parámetro se invalida la caché de `ParametrosPort` después del commit;
  un rollback no la invalida.
- **CUÁNDO:** el lector ya había cacheado el valor anterior.
- **ENTONCES:** la siguiente lectura devuelve el valor nuevo sin esperar el TTL.
- **Verificación:** `invalidaDespuesDelCommit`, `noInvalidaSiLaTransaccionHaceRollback` (U),
  `parametroActualizadoInvalidaLaCacheYSeVeEnLaConsultaPosterior` (PG).

### C20 — Auditoría con actor y traceId [ADR D12]

- **QUÉ:** cada cambio exitoso registra actor (`sub`), acción, entidad, id, detalle y `traceId`.
- **CUÁNDO:** cambio de rol, certificación o parámetro.
- **ENTONCES:** una fila en `auditoria_evento` con el `trace_id` de la solicitud.
- **Verificación:** `cambiarRolSePersisteYAuditaConActorYTraceId` (CTX), `cambioDeRolPersisteYLaAuditoriaGuardaActorYTraceId` (PG).

### C21 — Sin auditoría de escrituras inexistentes [ADR D12]

- **QUÉ:** repetir el mismo rol o el mismo valor no genera auditoría.
- **CUÁNDO:** el estado destino es igual al actual.
- **ENTONCES:** 200 sin INSERT/UPDATE de auditoría.
- **Verificación:** `mismoRolNoAudita`, `parametroSinCambiosNoAudita` (U).

### C22 — Arquitectura hexagonal [ADR D1]

- **QUÉ:** dominio y aplicación no dependen de Spring ni de infraestructura.
- **CUÁNDO:** corre `HexagonalArchitectureTest`.
- **ENTONCES:** 5 reglas en verde.
- **Verificación:** `HexagonalArchitectureTest` (U).

### C23 — Guard de CI [ADR D4]

- **QUÉ:** `AdministracionPostgresIntegrationTest` está en `esperadas` de
  `.github/workflows/ci.yml`.
- **CUÁNDO:** corre CI.
- **ENTONCES:** la suite se ejecuta con Docker y no se omite.
- **Verificación:** `gh pr checks` del PR.

### C24 — Sin migración y sin contaminar semillas [ADR D4]

- **QUÉ:** no se añade `V*.sql`; la suite PG restaura `parametro_sistema` y borra solo sus usuarios
  y certificaciones; la auditoría se consulta por `traceId` único.
- **CUÁNDO:** se revisa el diff y termina cada test PG.
- **ENTONCES:** `MigracionesIntegrationTest` sigue viendo las semillas intactas.
- **Verificación:** `MigracionesIntegrationTest` (PG), `@BeforeEach`/`@AfterEach` de la suite nueva.
