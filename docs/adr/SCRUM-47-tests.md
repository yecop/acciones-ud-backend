# SCRUM-47 — Matriz criterio → test

| Criterio | Test | Entrada | Resultado esperado | Tipo |
|---|---|---|---|---|
| C1 | `catalogoJdbcLeeHorariosFeriadosYRestricciones` | BD con V1..V15 (5 mercados, 6 feriados) | Adaptador JDBC devuelve zonas/horarios de `mercado` y feriados de `feriado_mercado` | PG |
| C1 | `configuracionMercadoUsaAdaptadorJdbc` | Contexto `dev` con BD (`PostgresSpringSupport`) | `MercadoCatalogoPort` es instancia de `MercadoCatalogoJdbcAdapter` | PG |
| C2 | `configuracionMercadoUsaAdaptadorEnMemoria` | Contexto `test` sin BD | `MercadoCatalogoPort` es `MercadoCatalogoAdapter`; contexto arranca | CTX |
| C3 | `cambioDeHorarioSeReflejaEnConsultaPosterior` | Escritura en memoria + consulta | Segunda lectura devuelve el horario nuevo | U |
| C3, C5 | `cambioDeConfiguracionSeReflejaEnConsultasPosteriores` | PUT + GET REST contra BD | GET devuelve el valor actualizado | PG |
| C5 | `actualizarHorarioPersisteYAudita` | Solicitud válida | `actualizarHorario` + auditoría `HORARIO_MERCADO_ACTUALIZADO` | U |
| C5 | `catalogoJdbcLeeHorariosFeriadosYRestricciones` | UPDATE JDBC + `buscarPorCodigo` | Horario nuevo en el snapshot | PG |
| C6 | `agregarFeriadoPersisteYAudita` | Fecha válida | `agregarFeriado` + auditoría `FERIADO_MERCADO_ALTA` | U |
| C6 | `feriadoCreadoSeReflejaEnElEstado` | POST REST + GET estado en la fecha | `abierto=false`, restricción `FERIADO` | PG |
| C7 | `eliminarFeriadoPersisteYAudita` | Fecha existente | DELETE + auditoría `FERIADO_MERCADO_BAJA` | U |
| C8 | `agregarRestriccionPersisteYAudita` | Ventana válida | INSERT activa + auditoría `RESTRICCION_MERCADO_ALTA` | U |
| C8 | `restriccionVigenteCierraElMercado` | Restricción activa dentro de la ventana | `abierto=false`, lista contiene `RESTRICCION_MERCADO` | U |
| C8, C23 | `restriccionVigenteCierraElMercadoConOverrideDelProveedor` | Misma ventana con `abiertoReportado=true` | Sigue `CERRADO`, sin `ESTADO_REPORTADO` | U |
| C8, C23 | `feriadoDeLaBdCierraElMercadoInclusoConOverrideDelProveedor` | Feriado vigente + `abiertoReportado=true` | `CERRADO` con `FERIADO`, sin `ESTADO_REPORTADO` | U |
| C8 | `restriccionesSolapadasAnuncianElUltimoFin` | Dos ventanas solapadas | `proximaApertura` = fin más tardío | U |
| C17 | `restriccionSinFinNoAnunciaApertura`, `restriccionSinFinPrevaleceSobreOtraConFin` | `terminaEn=null` dentro de la ventana | `CERRADO` y `proximaApertura()` vacío | U |
| C8 | `restriccionCreadaSeReflejaEnElEstado` | POST REST + GET estado en la ventana | Estado cerrado y restricción presente | PG |
| C9 | `desactivarRestriccionPersisteYAudita` | UUID existente | `activa=FALSE` + auditoría `RESTRICCION_MERCADO_BAJA` | U |
| C9 | `restriccionCreadaSeReflejaEnElEstado` | POST + DELETE + GET estado | Sin restricción vigente tras la baja | PG |
| C9 | `bajaDeRecursoInexistenteDevuelve404`, `bajaInexistenteDevuelve404YNoAudita` | DELETE con id inexistente | 404 `CONFIGURACION_MERCADO_NO_ENCONTRADO`, sin auditoría | CTX/PG |
| C10 | `zonaIanaInvalidaSeRechaza` | `Marte/Ciudad` y `+05:00` | `ValidacionException("zonaHoraria")`; sin escritura | U |
| C10 | `zonaIanaInvalidaDevuelve400` | PUT REST con zona inválida | 400 `VALIDACION_FALLIDA` | CTX |
| C11 | `zonaIanaValidaSeAceptaYRespetaDst` | `America/New_York` en dos fechas | Horario local estable, instantes UTC distintos | U |
| C12 | `rangoHorarioInvalidoSeRechaza` | `10:00` → `09:00` | `ValidacionException("horaCierre")`; sin escritura | U |
| C12 | `horarioInvalidoNoSePersiste` | PUT REST con rango invertido | 400 y BD sin cambios | PG |
| C13 | `formatoHorarioInvalidoSeRechaza` | `25:00`, `null` | `ValidacionException("horaApertura")` | U |
| C14 | `fechaFeriadoInvalidaSeRechaza` | `2026-13-45` | `ValidacionException("fecha")`; sin INSERT | U |
| C14 | `fechaInvalidaDevuelve400` | POST REST con fecha inválida | 400 `VALIDACION_FALLIDA` | CTX |
| C15 | `textosYLongitudesSeValidan` | Descripción/motivo vacíos o largos, con espacios | `ValidacionException` o texto normalizado | U |
| C16 | `ventanaRestriccionInvalidaSeRechaza` | `termina <= inicia`, instante malo | `ValidacionException("terminaEn"|"iniciaEn")` | U |
| C16 | `restriccionInvalidaNoSePersiste` | POST REST con ventana invertida | 400 y BD sin cambios | PG |
| C17 | `restriccionSinFechaFinEsVigente` | `terminaEn=null` | Fila con fin nulo y vigente | U |
| C18 | `mercadoDesconocidoSeRechaza` | `XNAS` | `MercadoNoEncontradoException`; sin escritura | U |
| C18 | `mercadoDesconocidoDevuelve404` | PUT REST con `XXXX` | 404 `MERCADO_NO_ENCONTRADO` | CTX |
| C19 | `operacionesRequierenRolAdmin` | Sin credenciales, `.roles("INVERSIONISTA")` y `.roles("ADMIN")` en las 5 rutas | 401 `NO_AUTENTICADO` / 403 `ACCESO_DENEGADO` / 200 | CTX |
| C19 | `tokenSinRolAdminEsRechazado` | JWT con `claim("rol","INVERSIONISTA")` | 403 + `ACCESO_DENEGADO` | CTX |
| C20 | `cadaEscrituraAuditaUnaVez` | Las cinco operaciones | Una auditoría por operación, con actor, entidad y detalle | U |
| C20 | `auditoriaDeCambioDeHorarioSePersiste` | PUT REST con JWT `sub` | `auditoria_evento` con actor, acción y `trace_id` | PG |
| C21 | `falloDeAuditoriaDeshaceElCambio` | Auditoría lanza excepción | Repositorio restaurado | U |
| C22 | `feriadoRepetidoNoSeDuplica` | Dos POST iguales | Una fila, dos auditorías | PG |
| C23 | `restriccionFueraDeVentanaNoAfecta` | Restricción futura/pasada | Sin restricción en el estado | U |
| C24 | `feriadoCreadoSeReflejaEnElEstado` | Reloj fijo en 2026-02-16 + feriado creado por admin en LSE | Estado cerrado con `FERIADO` | PG |
| C25 | `MercadoTest.HorarioDeVerano` + `zonaIanaValidaSeAceptaYRespetaDst` | Antes/después de DST | Hora local configurada; UTC cambia | U |
| C26 | `MercadoControllerIntegrationTest` | GET públicos | 200 con la misma forma | CTX |
| C27 | Revisión del diff | Sin `PublicadorEventosPort`/`movimiento_fondos` nuevos | Cero referencias nuevas | — |
| C28 | `HexagonalArchitectureTest` | Arquitectura | 5 tests en verde | U |
| C29 | `gh pr checks` | CI | Suite PG ejecutada y job verde | CI |
| C30 | `limpiezaConservaLasSemillas`, `@BeforeEach`/`@AfterEach` de la suite PG + `MigracionesIntegrationTest` | Semillas modificadas y restauradas; filas propias borradas | 5 mercados y 6 feriados semilla intactos | PG |
| C31 | `altaDeRestriccionRespondeConSuId` | POST con JWT admin | 201 con `entidadId` UUID; `DELETE /{id}` desactiva | CTX |
| C15 | `textosYLongitudesSeValidan` | Zona de 41 caracteres, motivo de 201 | `ValidacionException("zonaHoraria"|"motivo")` | U |

## Changelog de la revisión adversarial (ronda 1, pre-implementación)

- `[A1-CRÍTICO]` La restricción pasa a prevalecer sobre el override del proveedor y la apertura se
  ajusta al fin de ventana: tests `restriccionVigenteCierraElMercadoConOverrideDelProveedor` y
  `restriccionSinFinNoAnunciaApertura`.
- `[A2-MAYOR]` El controlador admin no lleva `@Profile` y sí `@PreAuthorize` en cada método.
- `[A3-MAYOR]` C19 distingue 401 sin credenciales de 403 con rol no admin.
- `[A4-MAYOR]` El servicio envuelve `IllegalArgumentException` en `MercadoNoEncontradoException`;
  test `mercadoDesconocidoSeRechaza` y `mercadoDesconocidoDevuelve404`.
- `[A5-MAYOR]` `@Profile` complementario en los dos adaptadores del catálogo; test de contexto.
- `[A6-MAYOR]` `configuracionMercadoUsaAdaptadorJdbc` reclasificado como PG con `dev`.
- `[A7-MAYOR]` La suite PG restaura semillas y consulta auditoría por `trace_id` único.
- `[A8-MAYOR]` `creada_por_id` queda `NULL`; el actor solo se escribe en auditoría.
- `[A9-MENOR]` Ventana UTC semiabierta documentada, `id` en la respuesta, longitudes validadas y
  reloj fijo en la suite PG.

## Changelog de la revisión adversarial (ronda 2, sobre el diff final)

- `[R1-CRÍTICO]` Consulta separada `SQL_MERCADO_POR_CODIGO` (`WHERE` antes de `ORDER BY`): la
  concatenación anterior generaba SQL inválido y rompía `buscarPorCodigo` y la suite PG.
- `[R2-MAYOR]` `proximaAperturaFin` usa el vencimiento más tardío de las vigentes; si alguna no tiene
  fin, no anuncia apertura. Tests de solapamiento y sin fin.
- `[R3-MAYOR]` Los feriados de BD también imponen cierre administrativo y suprimen
  `ESTADO_REPORTADO`; test `feriadoDeLaBdCierraElMercadoInclusoConOverrideDelProveedor`.
- `[R4-MAYOR]` El puerto de escritura devuelve `boolean`; las bajas inexistentes o de otro mercado
  devuelven 404 `CONFIGURACION_MERCADO_NO_ENCONTRADO` sin auditar. El adaptador en memoria conserva
  el histórico con baja lógica. Tests U/CTX/PG.
- `[R5-MAYOR]` La matriz ya no reclama pruebas inexistentes: se añadieron las de persistencia/auditoría
  en PG y se corrigieron los nombres reales de los tests.
- `[R6-MENOR]` ADR actualizado a IMPLEMENTADO con el registro de esta ronda.
- `[R7-MENOR]` `HH:mm` estricto y normalización con `strip()` antes de validar y persistir.
- `[R8-MENOR]` `tiempoRestanteSesion` deriva de `evaluarEstado` y respeta cierres administrativos.

Verificación local tras los arreglos: `SPRING_PROFILES_ACTIVE=test ./mvnw -B clean verify` →
455 tests, 0 fallos, 71 omitidos (suites PostgreSQL sin Docker; el guard de CI las exige).
