# SCRUM-47 — Criterios verificables

Convención: **U** = test unitario, **CTX** = test de contexto/Spring, **PG** = PostgreSQL real,
**ADR** = decisión arquitectónica. Los criterios son independientes y se trazan en
`SCRUM-47-tests.md`.

### C1 — El catálogo se lee de la BD [ADR D1, CA1]

- **QUÉ:** en perfiles con BD, `MercadoCatalogoPort` es `MercadoCatalogoJdbcAdapter`; consulta
  `mercado`, `feriado_mercado` y `restriccion_mercado` en cada llamada.
- **CUÁNDO:** la aplicación arranca con `dev`/producción y hay un `JdbcTemplate`.
- **ENTONCES:** `listarMercados` y `consultarEstado` devuelven los valores de las tablas, no los
  literales del adaptador hardcoded.
- **Verificación:** `configuracionMercadoUsaAdaptadorJdbc` (PG), `catalogoJdbcLeeHorariosFeriadosYRestricciones` (PG).

### C2 — El catálogo hardcoded solo existe en `test` [ADR D2]

- **QUÉ:** `MercadoCatalogoAdapter` lleva `@Profile("test")` y `MercadoCatalogoJdbcAdapter` `@Profile("!test")`; no hay dos beans `MercadoCatalogoPort`.
- **CUÁNDO:** arranca cualquier contexto.
- **ENTONCES:** el contexto arranca sin `NoUniqueBeanDefinitionException` ni falta de `JdbcTemplate`.
- **Verificación:** `configuracionMercadoUsaAdaptadorEnMemoria` (CTX), `configuracionMercadoUsaAdaptadorJdbc` (PG), `MercadoControllerIntegrationTest` (CTX).

### C3 — Sin caché de configuración [ADR D3]

- **QUÉ:** ni el adaptador JDBC ni el caso de uso memoizan mercados/feriados/restricciones.
- **CUÁNDO:** se repite una consulta tras una escritura.
- **ENTONCES:** la segunda consulta relee la BD y ve el valor nuevo.
- **Verificación:** `cambioDeHorarioSeReflejaEnConsultaPosterior` (U), `cambioDeConfiguracionSeReflejaEnConsultasPosteriores` (PG).

### C4 — Sin migración nueva [ADR D4]

- **QUÉ:** no se añade archivo `V*.sql`; no se reescriben V2/V14/V15.
- **CUÁNDO:** se revisa el diff.
- **ENTONCES:** Flyway no ve saltos de versión nuevos y no hay conflicto con #24/#25/#26.
- **Verificación:** `sinMigracionNueva` (revisión del diff).

### C5 — Horario editable [CA2]

- **QUÉ:** `PUT .../horario` actualiza `zona_horaria`, `hora_apertura` y `hora_cierre` de `mercado`.
- **CUÁNDO:** un admin envía una zona IANA y un rango válidos.
- **ENTONCES:** respuesta 200 y la fila queda modificada.
- **Verificación:** `actualizarHorarioPersisteYAudita` (U), `cambioDeConfiguracionSeReflejaEnConsultasPosteriores` (PG).

### C6 — Feriado editable [CA2]

- **QUÉ:** `POST .../feriados` inserta/actualiza `(mercado_id, fecha, descripcion)`.
- **CUÁNDO:** un admin da una fecha ISO y descripción no vacía.
- **ENTONCES:** la fila existe y el estado del mercado en esa fecha incluye restricción `FERIADO`.
- **Verificación:** `agregarFeriadoPersisteYAudita` (U), `feriadoCreadoSeReflejaEnElEstado` (PG).

### C7 — Baja de feriado [CA2]

- **QUÉ:** `DELETE .../feriados/{fecha}` elimina la fila por `(mercado, fecha)`.
- **CUÁNDO:** el feriado existe.
- **ENTONCES:** consultas posteriores ya no lo muestran y se audita la baja.
- **Verificación:** `eliminarFeriadoPersisteYAudita` (U).

### C8 — Restricción editable con ventana temporal [CA2]

- **QUÉ:** `POST .../restricciones` inserta una fila activa con `inicia_en`, `termina_en` y `motivo`, y responde con su `id`.
- **CUÁNDO:** un admin define una ventana válida, incluso si un proveedor reporta apertura.
- **ENTONCES:** la restricción aparece en el estado dentro de `[inicia_en, termina_en)`, fuerza `CERRADO` y prevalece sobre el override; no se anuncia `ESTADO_REPORTADO`.
- **Verificación:** `agregarRestriccionPersisteYAudita` (U), `restriccionVigenteCierraElMercado`, `restriccionVigenteCierraElMercadoConOverrideDelProveedor` (U), `restriccionCreadaSeReflejaEnElEstado` (PG).

### C9 — Baja de restricción es lógica [ADR D10]

- **QUÉ:** `DELETE .../restricciones/{id}` hace `UPDATE activa=FALSE`, sin `DELETE` físico.
- **CUÁNDO:** la restricción existe y está activa.
- **ENTONCES:** deja de influir en el estado, conserva la fila y se audita.
- **Verificación:** `desactivarRestriccionPersisteYAudita` (U), `restriccionCreadaSeReflejaEnElEstado` (PG, tras la baja), `bajaDeRecursoInexistenteDevuelve404` (CTX), `bajaInexistenteDevuelve404YNoAudita` (PG).

### C10 — Zona IANA válida [CA3]

- **QUÉ:** la zona debe pertenecer a `ZoneId.getAvailableZoneIds()` (nombres IANA) antes de escribir.
- **CUÁNDO:** zona inexistente (`Marte/Ciudad`) o vacía.
- **ENTONCES:** `ValidacionException("zonaHoraria", ...)`; HTTP 400 `VALIDACION_FALLIDA`; sin UPDATE.
- **Verificación:** `zonaIanaInvalidaSeRechaza` (U), `zonaIanaInvalidaDevuelve400` (CTX).

### C11 — Zona IANA válida aceptada [CA3]

- **QUÉ:** zonas IANA reals incluyendo alias y DST son aceptadas.
- **CUÁNDO:** `America/New_York`, `Europe/London`, `Australia/Sydney`.
- **ENTONCES:** se persisten y el cálculo de estado sigue respetando DST.
- **Verificación:** `zonaIanaValidaSeAceptaYRespetaDst` (U), `MercadoTest.HorarioDeVerano` (U).

### C12 — Orden horario [CA3]

- **QUÉ:** `horaApertura < horaCierre` con `LocalTime`.
- **CUÁNDO:** cierre igual o anterior a la apertura.
- **ENTONCES:** `ValidacionException("horaCierre", ...)`; HTTP 400; sin UPDATE.
- **Verificación:** `rangoHorarioInvalidoSeRechaza` (U), `horarioInvalidoNoSePersiste` (PG).

### C13 — Formato de horas [CA3]

- **QUÉ:** horas se parsean como `LocalTime` ISO.
- **CUÁNDO:** `"25:00"`, `null`, cadena vacía.
- **ENTONCES:** `ValidacionException("horaApertura"|"horaCierre", ...)`; sin UPDATE.
- **Verificación:** `formatoHorarioInvalidoSeRechaza` (U).

### C14 — Fecha de feriado válida [CA3]

- **QUÉ:** `LocalDate.parse` estricto `yyyy-MM-dd`.
- **CUÁNDO:** `"2026-13-45"` o `null`.
- **ENTONCES:** `ValidacionException("fecha", ...)`; HTTP 400; sin INSERT.
- **Verificación:** `fechaFeriadoInvalidaSeRechaza` (U), `fechaInvalidaDevuelve400` (CTX).

### C15 — Descripción y motivo obligatorios [CA3]

- **QUÉ:** `descripcion` (≤120) y `motivo` (≤200) no nulos ni vacíos; la zona (≤40) y el nombre se validan antes de escribir.
- **CUÁNDO:** cadena vacía, `null` o mayor que 120/200/40 caracteres.
- **ENTONCES:** `ValidacionException("descripcion"|"motivo", ...)`; sin escritura.
- **Verificación:** `textosYLongitudesSeValidan` (U).

### C16 — Ventana de restricción válida [CA3]

- **QUÉ:** `inicia_en` y `termina_en` se parsean como `Instant` y `termina_en > inicia_en` si existe.
- **CUÁNDO:** instantes mal formados, nulos o ventana invertida/igual.
- **ENTONCES:** `ValidacionException("iniciaEn"|"terminaEn", ...)`; sin INSERT.
- **Verificación:** `ventanaRestriccionInvalidaSeRechaza` (U), `restriccionInvalidaNoSePersiste` (PG).

### C17 — Restricción sin fin es válida [CA3]

- **QUÉ:** `terminaEn` opcional; `NULL` significa vigente hasta su baja explícita (crear otra no la desactiva).
- **CUÁNDO:** se crea una restricción sin `termina_en`.
- **ENTONCES:** se persiste con `termina_en=NULL`, aparece como vigente y no anuncia próxima apertura.
- **Verificación:** `restriccionSinFechaFinEsVigente`, `restriccionSinFinNoAnunciaApertura` (U), `restriccionCreadaSeReflejaEnElEstado` (PG).

### C18 — Código de mercado válido [CA3]

- **QUÉ:** `CodigoMercado.desde` se valida antes de escribir.
- **CUÁNDO:** código desconocido (`XNAS`).
- **ENTONCES:** el servicio envuelve el `IllegalArgumentException` en `MercadoNoEncontradoException` → HTTP 404; sin UPDATE/INSERT.
- **Verificación:** `mercadoDesconocidoSeRechaza` (U), `mercadoDesconocidoDevuelve404` (CTX).

### C19 — Solo administradores [CA4]

- **QUÉ:** todas las rutas admin exigen `hasRole("ADMIN")`.
- **CUÁNDO:** usuario sin autenticar, con rol `INVERSIONISTA` y con rol `ADMIN`.
- **ENTONCES:** 401 `NO_AUTENTICADO` sin credenciales; 403 `ACCESO_DENEGADO` con `INVERSIONISTA`; 200 con `ADMIN`; la BD no cambia en los rechazos.
- **Verificación:** `operacionesRequierenRolAdmin` (CTX), `tokenSinRolAdminEsRechazado` (CTX).

### C20 — Auditoría por cambio [ADR D9]

- **QUÉ:** cada escritura exitosa registra una fila `auditoria_evento` con acción, entidad, id y detalle.
- **CUÁNDO:** cualquiera de las cinco operaciones.
- **ENTONCES:** una fila, `resultado=EXITOSO`, `trace_id` no vacío, actor = `sub` del JWT si disponible.
- **Verificación:** `cadaEscrituraAuditaUnaVez` (U), `auditoriaDeCambioDeHorarioSePersiste` (PG).

### C21 — Rollback compartido [ADR D9]

- **QUÉ:** escritura y auditoría están dentro de `TransaccionPort`.
- **CUÁNDO:** falla la auditoría.
- **ENTONCES:** la escritura de negocio se deshace.
- **Verificación:** `falloDeAuditoriaDeshaceElCambio` (U).

### C22 — Upsert de feriado idempotente [ADR D10]

- **QUÉ:** repetir el mismo `POST` no duplica fila por `(mercado_id, fecha)`.
- **CUÁNDO:** dos altas del mismo feriado.
- **ENTONCES:** una fila, con la última descripción; dos registros de auditoría (una por operación).
- **Verificación:** `feriadoRepetidoNoSeDuplica` (PG), `agregarFeriadoPersisteYAudita` (U).

### C23 — Restricciones inactivas se ignoran [CA1]

- **QUÉ:** el adaptador JDBC solo carga `activa=TRUE`; el dominio filtra por `[inicia_en, termina_en)`.
- **CUÁNDO:** restricción desactivada o fuera de ventana (incluidos instantes UTC en los extremos).
- **ENTONCES:** no aparece en `restricciones()` ni cierra el mercado.
- **Verificación:** `restriccionVigenteCierraElMercado`, `restriccionFueraDeVentanaNoAfecta`, `restriccionVigenteCierraElMercadoConOverrideDelProveedor` (U), `restriccionCreadaSeReflejaEnElEstado` (PG, tras la baja).

### C24 — Feriados siguen vigentes [CA3]

- **QUÉ:** los feriados de BD alimentan `CalendarioFeriados` y cierran el mercado ese día.
- **CUÁNDO:** la fecha consultada es feriado.
- **ENTONCES:** estado `CERRADO` con restricción `FERIADO`.
- **Verificación:** `feriadoCreadoSeReflejaEnElEstado` (PG, con reloj fijo), `MercadoTest.Feriados` (U).

### C25 — DST intacto [CA3]

- **QUÉ:** el cambio de horario no altera el uso de `ZonedDateTime.of(fecha, hora, zona)`.
- **CUÁNDO:** se consulta antes y después del cambio a horario de verano.
- **ENTONCES:** la hora local configurada se mantiene y el instante UTC cambia con DST.
- **Verificación:** `zonaIanaValidaSeAceptaYRespetaDst` (U), `MercadoTest.HorarioDeVerano` (U).

### C26 — Contrato REST público estable [CA2]

- **QUÉ:** `GET /api/v1/mercados` y `GET /.../estado` mantienen su forma.
- **CUÁNDO:** se ejecutan las suites existentes.
- **ENTONCES:** siguen devolviendo 200 con los mismos campos.
- **Verificación:** `MercadoControllerIntegrationTest` (CTX), `cambioDeConfiguracionSeReflejaEnConsultasPosteriores` (PG).

### C27 — Sin eventos ni fondos [ADR D13]

- **QUÉ:** no se publican eventos nuevos ni se escribe `movimiento_fondos`.
- **CUÁNDO:** se revisa el diff.
- **ENTONCES:** cero referencias nuevas a `PublicadorEventosPort`/`movimiento_fondos` en el módulo mercado.
- **Verificación:** revisión del diff.

### C28 — Arquitectura hexagonal [ADR D5]

- **QUÉ:** dominio y aplicación no importan Spring ni infraestructura.
- **CUÁNDO:** corre `HexagonalArchitectureTest`.
- **ENTONCES:** 5 tests en verde.
- **Verificación:** `HexagonalArchitectureTest` (U).

### C29 — Guard de CI [ADR D3]

- **QUÉ:** la nueva suite PG se añade a `esperadas` en `.github/workflows/ci.yml`.
- **CUÁNDO:** corre CI.
- **ENTONCES:** la suite se ejecuta (no se omite) y el job queda verde.
- **Verificación:** `gh pr checks` del PR.

### C30 — Sin contaminación de tests PG [ADR D4]

- **QUÉ:** la suite PG guarda y restaura los horarios/descripciones de semilla que modifica, borra solo sus propias filas de feriado/restricción y no toca `auditoria_evento` (inmutable); para verificar auditoría filtra por un `trace_id` único.
- **CUÁNDO:** termina cada test.
- **ENTONCES:** `MigracionesIntegrationTest` sigue contando 5 mercados y 6 feriados semilla.
- **Verificación:** `MigracionesIntegrationTest` (PG), `@BeforeEach`/`@AfterEach` de la suite nueva.

### C31 — La alta de restricción devuelve su id [ADR D10]

- **QUÉ:** `ResultadoConfiguracionMercado.entidadId` contiene el UUID generado por la BD.
- **CUÁNDO:** un admin crea una restricción.
- **ENTONCES:** la respuesta HTTP 201 expone ese id y `DELETE /restricciones/{id}` puede desactivarla.
- **Verificación:** `restriccionCreadaSeReflejaEnElEstado` (PG), `operacionesRequierenRolAdmin` (CTX).
