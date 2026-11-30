# SCRUM-44 — Criterios verificables

Criterios numerados derivados de los cuatro criterios de la issue y de las decisiones del ADR
[`SCRUM-44-ejecucion-internacional-simulada.md`](SCRUM-44-ejecucion-internacional-simulada.md). Cada
uno tiene una condición observable y su forma de verificación. La matriz de tests está en
[`SCRUM-44-tests.md`](SCRUM-44-tests.md).

Origen: **[I1]** usa el mismo flujo y estados que el broker externo; **[I2]** registra precio,
cantidad, hora e identificador; **[I3]** una orden no se ejecuta dos veces; **[I4]** la transacción
indica claramente que la ejecución fue simulada; **[A]** decisión del ADR.

### C1 — Implementa el contrato común del broker [I1, A]

- **QUÉ:** el nuevo adaptador implementa `BrokerOrdenesPort` (`enviar`, `consultar`, `cancelar`).
- **CUÁNDO:** se activa con `accionesud.integraciones.broker-internacional=internacional-simulado`.
- **ENTONCES:** no cambian las firmas del puerto ni los DTOs `Solicitud` / `Respuesta`.
- **Verificación:** inspección de tipos en tests y aserción de bean activo con la propiedad.

### C2 — Los estados son los del broker compartido [I1, A]

- **QUÉ:** se usan `ACEPTADA`, `PARCIALMENTE_EJECUTADA`, `EJECUTADA`, `CANCELADA`, `RECHAZADA` y
  `EXPIRADA` de `OrdenBroker.Estado`.
- **CUÁNDO:** al enviar, consultar, cancelar o fijar un estado de prueba.
- **ENTONCES:** no existe un enum paralelo ni una traducción específica para LSE/TSE/ASX.
- **Verificación:** aserciones sobre `Respuesta.estado()` en la suite unitaria.

### C3 — Flujo enviar → consultar → cancelar [I1, A]

- **QUÉ:** `consultar` devuelve la misma respuesta que `enviar`; `cancelar` respeta estados finales.
- **CUÁNDO:** seInvoca la secuencia completa sobre un `idCliente`.
- **ENTONCES:** una orden `EJECUTADA` cancelada sigue `EJECUTADA`.
- **Verificación:** tests `consultaDevuelveElEstadoEnviado` y `estadoFinalNoSeDegrada`.

### C4 — Solo mercados internacionales soportados [I1, A]

- **QUÉ:** `mercadoCodigo` debe ser LSE, TSE o ASX.
- **CUÁNDO:** antes de registrar la orden en el adaptador.
- **ENTONCES:** NYSE/NASDAQ o desconocido se rechazan sin crear estado.
- **Verificación:** test `tickerDeMercadoNoInternacionalSeRechazaSinEjecutar`.

### C5 — Precio de ejecución trazable [I2, A]

- **QUÉ:** MARKET usa cotización en caché; LIMIT usa `precioLimite`; STOP usa `precioStop`.
- **CUÁNDO:** se construye el fill simulado.
- **ENTONCES:** el precio es positivo y se guarda con escala 4.
- **Verificación:** tests `mercadosInternacionalesResuelvenPrecioYEstado` y `tiposDeOrdenUsanSuPrecio`.

### C6 — Sin cotización no hay ejecución [I2, A]

- **QUÉ:** una orden MARKET sin `PrecioSimulacion.precio()` no se ejecuta.
- **CUÁNDO:** la caché no tiene cotización para el ticker.
- **ENTONCES:** se lanza `BrokerOrdenesNoDisponibleException`; no se inventa precio.
- **Verificación:** test `mercadoSinCotizacionNoSeEjecuta`.

### C7 — Cantidad ejecutada registrada [I2, A]

- **QUÉ:** la cantidad del fill es la solicitada (o la fijada en un parcial).
- **CUÁNDO:** se persiste `orden_ejecucion`.
- **ENTONCES:** `cantidad_ejecutada > 0` y coincide con la respuesta del broker.
- **Verificación:** aserción en tests unitarios y en el test JDBC.

### C8 — Hora de ejecución registrada [I2, A]

- **QUÉ:** `ejecutadaEn` viene del reloj inyectado en el adaptador.
- **CUÁNDO:** se crea y se persiste el fill.
- **ENTONCES:** la hora es la del reloj fijo en pruebas, no la de la sincronización.
- **Verificación:** test `registroDeEjecucionTieneIdCantidadPrecioYHora`.

### C9 — Identificador de ejecución registrado [I2, A]

- **QUÉ:** `idEjecucionExterna` determinista por mercado + `idCliente` + secuencia.
- **CUÁNDO:** se crea el fill y se guarda la transacción.
- **ENTONCES:** `referencia_externa` apunta a ese identificador.
- **Verificación:** tests `identificadoresSonDeterministasTrasReinicio` y el test JDBC.

### C10 — Identificador de orden estable [I2, A]

- **QUÉ:** `idExterno` es `ord-int-sim-<MERCADO>-<idCliente>`.
- **CUÁNDO:** se reenvía la misma solicitud.
- **ENTONCES:** el id externo no cambia.
- **Verificación:** test `segundoEnvioNoCreaSegundaOrdenNiSegundoEvento`.

### C11 — Idempotencia por `idCliente` [I3, A]

- **QUÉ:** un mismo `idCliente` produce una sola orden y una sola ejecución.
- **CUÁNDO:** se envía dos veces o dos hilos envían a la vez.
- **ENTONCES:** una fila en `orden_ejecucion`, una transacción y un evento.
- **Verificación:** tests `segundoEnvioNoCreaSegundaOrdenNiSegundoEvento` y
  `dosHilosConcurrentesSoloUnaEjecucionYUnEvento`.

### C12 — Idempotencia tras reinicio [I3, A]

- **QUÉ:** aunque el adaptador vuelva a construirse, la base impide otra ejecución.
- **CUÁNDO:** el caso de uso se ejecuta de nuevo con el mismo `ordenId`.
- **ENTONCES:** `buscarTransaccion` devuelve la existente y no hay nueva llamada al broker.
- **Verificación:** test `trasReinicioDelAdaptadorNoSeReejecuta`.

### C13 — Restricciones de base contra duplicados [I3, A]

- **QUÉ:** `orden_ejecucion.id_ejecucion_externa` y `transaccion.orden_id` son únicas.
- **CUÁNDO:** se intenta insertar dos veces el mismo fill.
- **ENTONCES:** el segundo INSERT no crea fila; la restricción se mantiene.
- **Verificación:** test JDBC `migracionV17CreaIndicesSinCambiarContrato`.

### C14 — Transacción marcada como simulada [I4, A]

- **QUÉ:** `transaccion.simulada` se escribe explícitamente `TRUE`.
- **CUÁNDO:** se consolida la ejecución internacional.
- **ENTONCES:** una consulta `WHERE simulada = TRUE` devuelve la fila.
- **Verificación:** test JDBC `transaccionQuedaMarcadaComoSimuladaEnBase`.

### C15 — No se consume una transacción real [I4, A]

- **QUÉ:** `buscarTransaccion` filtra por `simulada = TRUE`.
- **CUÁNDO:** existe una transacción no simulada con el mismo `ordenId`.
- **ENTONCES:** el caso de uso no la devuelve como resultado de SCRUM-44.
- **Verificación:** tests `transaccionRealPrevioNoSeDevuelveComoSimulada` (PG) y
  `transaccionRealPreviaSeRechazaSinLlamarAlBroker` (U).

### C16 — Trazabilidad conservada [I1, I4, A]

- **QUÉ:** el traceId de la solicitud llega a ejecución, transacción, auditoría y evento.
- **CUÁNDO:** el caso de uso se ejecuta dentro de `TransaccionPort`.
- **ENTONCES:** todos los registros comparten el mismo traceId.
- **Verificación:** test `traceIdSeConservaEnEjecucionYEvento`.

### C17 — Sin secretos ni llamadas reales [I1, A]

- **QUÉ:** no hay credenciales nuevas ni HTTP a mercados internacionales.
- **CUÁNDO:** se ejecuta la suite completa.
- **ENTONCES:** no aparece configuración de API key/secret para el adaptador.
- **Verificación:** revisión de configuración y tests (el precio se inyecta por `PrecioSimulacionPort`).

### C18 — Sin impacto en el broker por defecto [I1, A]

- **QUÉ:** con la propiedad ausente o `simulado`, el bean sigue siendo `BrokerOrdenesSimuladoAdapter`.
- **CUÁNDO:** arranca el contexto de Spring en perfil `test`.
- **ENTONCES:** `CompartidoIntegrationTest` sigue pasando.
- **Verificación:** test `configuracionMantieneElBrokerSimuladoPorDefecto`.

## Criterios añadidos en la revisión adversarial (ronda 1)

Prefijos `[Cn-Sev.]` iguales a los del ADR. Cada criterio crítico tiene test en
[`SCRUM-44-tests.md`](SCRUM-44-tests.md).

### C19 — La resolución de mercado es autoritativa `[C2-CRÍTICO]`

- **QUÉ:** se usa `PrecioSimulacion.mercadoCodigo`, no el sufijo del ticker.
- **CUÁNDO:** el adaptador recibe una solicitud.
- **ENTONCS:** un ticker con sufijo `.L` pero mercado NYSE se rechaza.
- **Verificación:** test `tickerConSufijoEnganosoNoSeEjecuta`.

### C20 — El contrato compartido no se modifica `[C3-CRÍTICO]`

- **QUÉ:** `OrdenBroker.Respuesta` sigue con seis componentes.
- **CUÁNDO:** se implementa el adaptador.
- **ENTONCES:** los tests compilan contra el DTO actual.
- **Verificación:** test `respuestaDelBrokerMantieneSuContrato`.

### C21 — El evento se publica una sola vez `[C5-CRÍTICO]`

- **QUÉ:** el evento `OrdenEjecutada` se publica solo si el INSERT del fill insertó fila.
- **CUÁNDO:** dos hilos o dos peticiones concurrentes.
- **ENTONCES:** el colector de eventos tiene un elemento.
- **Verificación:** test `dosHilosConcurrentesSoloUnaEjecucionYUnEvento`.

### C22 — Identificadores reproducibles `[C7-CRÍTICO]`

- **QUÉ:** los ids derivan de `mercado`, `idCliente` y secuencia.
- **CUÁNDO:** se reconstruye el adaptador con el mismo `idCliente`.
- **ENTONCES:** ids y hora del fill son idénticos.
- **Verificación:** test `identificadoresSonDeterministasTrasReinicio`.

### C23 — Estados finales no se degradan `[C8-MAYOR]`

- **QUÉ:** `cancelar` y `fijarEstado` no cambian `EJECUTADA`, `CANCELADA`, `RECHAZADA` ni `EXPIRADA`.
- **CUÁNDO:** se intenta una transición posterior.
- **ENTONCES:** la respuesta conserva el estado final.
- **Verificación:** test `estadoFinalNoSeDegrada`.

### C24 — El mercado cerrado no bloquea la simulación `[C10-MAYOR]`

- **QUÉ:** `mercadoAbierto=false` se registra como detalle pero no impide la simulación.
- **CUÁNDO:** el snapshot de mercado está cerrado.
- **ENTONCES:** la ejecución simulada se completa y la auditoría incluye `mercadoAbierto=false`.
- **Verificación:** test `mercadoCerradoSimulaYAuditaElEstado`.

### C25 — Bean condicional sin ambigüedad `[C11-MAYOR]`

- **QUÉ:** solo un `BrokerOrdenesPort` existe por configuración.
- **CUÁNDO:** se activa `internacional-simulado` o no se activa nada.
- **ENTONCES:** el contexto arranca sin `NoUniqueBeanDefinitionException`.
- **Verificación:** test `configuracionSeleccionaElAdaptadorInternacional`.

### C26 — Fill parcial no duplica cantidad `[C12-MAYOR]`

- **QUÉ:** repetir un fill parcial con el mismo id no aumenta el agregado.
- **CUÁNDO:** el repositorio recibe dos veces la misma ejecución.
- **ENTONCES:** `numeroEjecuciones` sigue en 1.
- **Verificación:** test `fillRepetidoNoSumaDosVeces`.

### C27 — Migración sin colisión `[C14-MAYOR]`

- **QUÉ:** la migración se llama V17 y no depende de V16 de SCRUM-43.
- **CUÁNDO:** se fusionan ambas ramas.
- **ENTONCES:** Flyway aplica ambas sin error de versión duplicada.
- **Verificación:** test `migracionV17RegistraEjecucionesSimuladasSinCambiarContrato`.

### C28 — Alcance sin API REST `[C13-MAYOR]`

- **QUÉ:** no se añade un endpoint que cree órdenes con FK incompletas.
- **CUÁNDO:** se revisa el cambio.
- **ENTONCES:** el caso de uso recibe un `ordenId` existente.
- **Verificación:** revisión del diff y firma de `EjecutarOrdenInternacionalUseCase`.

## Criterios añadidos en la revisión adversarial (ronda 2)

### C29 — `enviar` ejecuta directamente `[C20-MAYOR]`

- **QUÉ:** `enviar` devuelve `EJECUTADA` con cantidad y precio del fill único.
- **CUÁNDO:** el mercado y la cotización son válidos.
- **ENTONCES:** `ACEPTADA` solo aparece si se fija explícitamente en una prueba.
- **Verificación:** test `enviarDevuelveEjecutadaConFillUnico`.

### C30 — Mercado desconocido `[C21-MENOR]`

- **QUÉ:** `CodigoMercado.desde` lanza `IllegalArgumentException` para códigos no enumerados.
- **CUÁNDO:** `PrecioSimulacion.mercadoCodigo()` no es un mercado conocido.
- **ENTONCES:** el adaptador lanza `ValidacionException("mercado", ...)` y no registra orden.
- **Verificación:** test `mercadoDesconocidoSeRechazaConValidacionException`.

### C31 — Transacción real previa `[C16-CRÍTICO]`

- **QUÉ:** `EjecucionInternacionalRepositoryPort.existeTransaccion` detecta cualquier transacción.
- **CUÁNDO:** la orden ya tiene una transacción con `simulada=false`.
- **ENTONCES:** se lanza `ValidacionException("orden", ...)` antes de llamar al broker; la fila real
  no se convierte en simulada.
- **Verificación:** test `transaccionRealPreviaSeRechazaSinLlamarAlBroker`.

### C32 — Cotización ausente del proveedor `[C17-MAYOR]`

- **QUÉ:** `PrecioSimulacionAdapter` lanza `ProveedorNoDisponibleException`.
- **CUÁNDO:** no hay cotización en caché y `cotizacionObligatoria=true`.
- **ENTONCES:** el adaptador la traduce a `BrokerOrdenesNoDisponibleException` sin precio inventado.
- **Verificación:** test `proveedorSinCotizacionSeTraduceAErrorDeBroker`.

### C33 — Precio explícito no positivo `[C17-MAYOR]`

- **QUÉ:** LIMIT con `precioLimite <= 0` y STOP/TAKE_PROFIT con `precioStop <= 0`.
- **CUÁNDO:** se construye la solicitud de ejecución.
- **ENTONCES:** `ValidacionException` con campo `precioLimite` o `precioStop`, sin llamar al broker.
- **Verificación:** test `precioExplicitoNoPositivoSeRechaza`.

### C34 — Una sola instancia del broker `[C18-MAYOR]`

- **QUÉ:** `BrokerOrdenesPort` y `ProveedorEjecucionesSimuladasPort` son el mismo objeto.
- **CUÁNDO:** arranca el contexto con `internacional-simulado`.
- **ENTONCES:** `obtener(idCliente)` ve el fill creado por `enviar`.
- **Verificación:** test `configuracionUsaUnaSolaInstanciaDelAdaptador`.

### C35 — TraceId del reintento `[C19-MAYOR]`

- **QUÉ:** la transacción conserva el `trace_id` original en el `ON CONFLICT`.
- **CUÁNDO:** se repite el caso de uso con otro traceId.
- **ENTONCES:** el resultado usa el traceId persistido y no se publica otro evento.
- **Verificación:** test `reintentoConservaElTraceIdPersistido`.

### C36 — Sin credenciales nuevas para SCRUM-44

- **QUÉ:** el adaptador no lee API keys ni secrets; no se añaden al configuration.
- **CUÁNDO:** se revisa el diff (la configuración de Alpaca de SCRUM-43 puede existir, pero no es nueva).
- **ENTONCES:** no hay propiedades nuevas de credenciales en el cambio.
- **Verificación:** revisión del diff y test `configuracionNoAnadeCredenciales`.
