# Acciones UD - Backend API

Backend de la plataforma de Day Trading **Acciones UD**. Implementa un nucleo
hexagonal en Spring Boot para aislar la logica de negocio de los proveedores
externos (Alpaca, Alpha Vantage, Stripe), la persistencia y los canales de
entrada.

## Documentacion de referencia

- `AccionesUD-Docs/SAD_AccionesUD.pdf`: Documento de Diseno y Arquitectura de
  Software (SAD).
- `AccionesUD-Docs/API_Endpoints_AccionesUD_2-2.pdf`: contrato de API REST.
- `AccionesUD-Docs/2026-3 Instrumento Financiero.pdf`: enunciado del cliente.

## Stack

- Java 17
- Spring Boot 3.3.x
- Maven Wrapper (`./mvnw`)
- JUnit 5, Mockito, MockMvc y ArchUnit
- SpringDoc OpenAPI
- Spring Security con JWT (HS256) y MFA por correo
- PostgreSQL y Mailpit para desarrollo local

## Arquitectura

La solucion sigue un nucleo hexagonal organizado por modulos. Cada modulo
separa dominio, aplicacion, puertos y adaptadores:

```text
co.edu.udistrital.accionesud
├── shared
│   ├── domain
│   ├── application
│   └── infrastructure
├── auth
├── perfil
├── suscripciones
├── mercado
├── trading
├── comisionistas
├── cuenta
├── notificaciones
├── auditoria
└── administracion
```

Dentro de cada modulo:

```text
<modulo>/domain
<modulo>/application/port/in
<modulo>/application/port/out
<modulo>/application/service
<modulo>/application/dto
<modulo>/infrastructure/adapter/in/rest
<modulo>/infrastructure/adapter/out
<modulo>/infrastructure/config
```

Reglas verificadas con ArchUnit:

- El dominio solo depende de Java y de si mismo.
- El dominio no depende de Spring, de la aplicacion ni de los adaptadores.
- La aplicacion no depende de Spring ni de infraestructura.
- Los adaptadores pueden depender de dominio y aplicacion.

El build falla si se rompe alguna regla.

## Perfiles

| Perfil | Uso | Observaciones |
|---|---|---|
| `dev` | desarrollo local | PostgreSQL local, Swagger, datos demo y logs legibles con traceId |
| `test` | pruebas sin base de datos | DataSource y Flyway excluidos; health de correo y Redis desactivados; cotizaciones en caché de memoria y actualizador apagado |
| `staging` | ambiente público de pruebas | PostgreSQL y `AUTH_JWT_SECRET` obligatorios, Swagger activo para pruebas de API, health `when-authorized`, sin datos demo |
| `prod` | despliegue | PostgreSQL y `AUTH_JWT_SECRET` obligatorios, logs JSON, Swagger y datos demo deshabilitados |

El perfil por defecto es `dev`. La configuración común (correo, JWT, proveedores, CORS) está en `application.yml`; cada perfil solo aporta sus diferencias. Los datos demo están detrás de `accionesud.auth.demo.habilitado`, que solo es `true` en `dev`.

`test` es el perfil de las pruebas rápidas y de CI, no el ambiente público de aceptación. En `staging` y `prod`, `ValidadorConfiguracionDespliegue` falla el arranque si faltan `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` o un `AUTH_JWT_SECRET` de al menos 32 caracteres; en `staging` también exige `ACCIONESUD_CORS_ALLOWED_ORIGINS` con la URL pública del frontend.

## Ejecucion

```bash
./mvnw spring-boot:run
# o
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

La aplicacion queda en `http://localhost:8080`.

## Pruebas

```bash
./mvnw test
./mvnw -Dtest=OrdenesJdbcAdapterIntegrationTest test
./mvnw -B clean verify
```

`verify` ejecuta pruebas unitarias, pruebas de integracion y reglas ArchUnit.

Las pruebas con infraestructura real son dieciocho. Las que necesitan PostgreSQL
(`AuthIntegrationTest`, `RegistroIntegrationTest`, `PerfilIntegrationTest`,
`MigracionesIntegrationTest`, `AuditoriaPostgresIntegrationTest`,
`NotificacionesPostgresIntegrationTest`, `CuentaFondosPostgresIntegrationTest`,
`ComisionistasPostgresIntegrationTest`, `SuscripcionesPostgresIntegrationTest`,
`PropuestasPostgresIntegrationTest`, `SeguimientoPostgresIntegrationTest`, `OrdenesJdbcAdapterIntegrationTest` y las
de SCRUM-58 (`SeguridadEndpointsPostgresIntegrationTest`, `ServiciosPerifericosCaidosPostgresIntegrationTest`,
`AlpacaCaidoPostgresIntegrationTest` y `CargaPostgresIntegrationTest`) comparten un unico contenedor `postgres:16-alpine` gestionado
desde `src/test/java/co/edu/udistrital/accionesud/support`; el datasource y Flyway
(`classpath:db/migration`) se registran de forma centralizada y antes de cada prueba se
limpian las tablas `auth_*` con `src/test/resources/db/limpiar-datos.sql`.
`RedisCotizacionCacheAdapterIntegrationTest` usa Redis 7 y `CanalCorreoMailpitIntegrationTest`
usa Mailpit (SMTP real) con Testcontainers. Cada prueba
debe crear sus propios datos con identificadores unicos y reloj controlado cuando evalúe
horarios de mercado. Todas usan `@Testcontainers(disabledWithoutDocker = true)`: sin Docker
se omiten en local, pero el guard de CI falla si alguna se omite. Por ello se necesita Docker
para validar `clean verify` en CI.

## Endpoints base

| Metodo | Ruta | Descripcion |
|---|---|---|
| GET | `/actuator/health` | estado de la aplicacion |
| GET | `/v3/api-docs` | especificacion OpenAPI |
| GET | `/swagger-ui.html` | interfaz Swagger UI |
| POST | `/api/v1/auth/registro` | registro de usuario y alta en Alpaca sandbox (público) |
| POST | `/api/v1/auth/login` | valida credenciales y envía código MFA |
| POST | `/api/v1/auth/mfa/verificar` | valida el código y emite access/refresh tokens |
| POST | `/api/v1/auth/mfa/reenviar` | reenvía el código MFA |
| POST | `/api/v1/auth/refresh` | rota el refresh token |
| POST | `/api/v1/auth/logout` | revoca la sesión autenticada |
| POST | `/api/v1/admin/altas/reintentar` | reintenta altas pendientes (rol ADMIN) |
| GET | `/api/v1/admin/roles` | catálogo de roles (rol ADMIN) |
| GET | `/api/v1/admin/usuarios` | lista usuarios con rol y certificación vigente (rol ADMIN) |
| PUT | `/api/v1/admin/usuarios/{id}/rol` | asigna un rol del catálogo a un usuario (rol ADMIN) |
| GET | `/api/v1/admin/comisionistas` | certificaciones de comisionistas (rol ADMIN) |
| PUT | `/api/v1/admin/comisionistas/{id}/certificacion` | aprueba o actualiza una certificación (rol ADMIN) |
| GET | `/api/v1/admin/parametros` | parámetros de negocio (rol ADMIN) |
| PUT | `/api/v1/admin/parametros/{clave}` | actualiza un parámetro de negocio (rol ADMIN) |
| GET | `/api/v1/restricciones` | lista restricciones activas e inactivas (roles ADMIN y LEGAL) |
| POST | `/api/v1/ordenes` | crea orden MARKET o LIMIT; reserva efectivo o acciones (roles INVERSIONISTA y COMISIONISTA) |
| POST | `/api/v1/ordenes/simulacion` | estima total, comisión y fondos; no crea órdenes ni reserva saldo |
| GET | `/api/v1/ordenes` | consulta órdenes con filtros y paginación del inversionista autenticado o cliente autorizado |
| GET | `/api/v1/ordenes/{id}` | consulta el detalle de una orden propia o autorizada |
| GET | `/api/v1/ordenes/{id}/historial` | consulta historial de estados paginado |
| GET | `/api/v1/ordenes/{id}/transacciones` | consulta transacciones de ejecución paginadas |
| POST | `/api/v1/ordenes/{id}/cancelar` (alias: `/cancelacion`) | cancela una orden pendiente no enviada al broker y libera sus reservas |
| GET | `/api/v1/perfil` | datos del inversionista autenticado (rol INVERSIONISTA) |
| PATCH | `/api/v1/perfil` | actualiza datos del perfil de forma parcial |
| GET | `/api/v1/perfil/preferencias` | preferencias operativas (valores por defecto si no se han guardado) |
| PUT | `/api/v1/perfil/preferencias` | reemplaza las preferencias |
| GET | `/api/v1/notificaciones` | bandeja del usuario autenticado (roles INVERSIONISTA y COMISIONISTA) |
| PATCH | `/api/v1/notificaciones/{id}/leida` | marca una notificación como leída (idempotente) |
| PATCH | `/api/v1/notificaciones/leidas` | marca todas las no leídas; responde `{ "marcadas": n }` |
| GET | `/api/v1/auditoria/eventos` | eventos de auditoría con filtros y paginación (rol LEGAL) |
| GET | `/api/v1/cuenta/saldo` | saldo de la cuenta del usuario autenticado |
| POST | `/api/v1/cuenta/depositos` | depósito simulado (rol INVERSIONISTA, `Idempotency-Key`) |
| POST | `/api/v1/cuenta/retiros` | retiro simulado (rol INVERSIONISTA, `Idempotency-Key`) |
| GET | `/api/v1/cuenta/movimientos` | historial de movimientos de fondos |
| POST | `/api/v1/cuenta/recargas` | recarga con Stripe Checkout (rol INVERSIONISTA, `Idempotency-Key`) |
| POST | `/api/v1/pagos/stripe/webhook` | avisos firmados de Stripe (público, verifica `Stripe-Signature`) |
| GET | `/api/v1/suscripciones/planes` | planes premium (rol INVERSIONISTA) |
| GET | `/api/v1/suscripciones/actual` | suscripción más reciente; `{"estado":"BASICA"}` si nunca tuvo |
| POST | `/api/v1/suscripciones/checkout` | crea la suscripción PENDIENTE y la sesión de Stripe Checkout |
| DELETE | `/api/v1/suscripciones/actual` | cancela la suscripción vigente, también en Stripe |
| POST | `/api/v1/suscripciones/stripe/webhook` | avisos firmados de Stripe sobre suscripciones (público) |
| GET | `/api/v1/watchlist` | watchlist del inversionista premium (activos y eliminados) |
| POST | `/api/v1/watchlist` | agrega una acción `{ticker}` |
| DELETE | `/api/v1/watchlist/{ticker}` | elimina sin borrar |
| PATCH | `/api/v1/watchlist/{ticker}` | reactiva o elimina `{activa}` |
| GET | `/api/v1/alertas` | alertas de precio del inversionista premium |
| POST | `/api/v1/alertas` | crea `{ticker, condicion, precioObjetivo}` |
| DELETE | `/api/v1/alertas/{id}` | desactiva sin borrar |
| PATCH | `/api/v1/alertas/{id}` | reactiva o desactiva `{activa}` |
| GET | `/api/v1/comisionistas` | comisionistas activos y con certificación vigente (rol INVERSIONISTA) |
| GET | `/api/v1/perfil/comisionista` | comisionista vigente del inversionista; 204 si no tiene |
| PUT | `/api/v1/perfil/comisionista` | asigna o cambia el comisionista |
| DELETE | `/api/v1/perfil/comisionista` | finaliza la relación vigente |
| GET | `/api/v1/clientes` | clientes con relación vigente (rol COMISIONISTA) |
| GET | `/api/v1/clientes/{id}` | detalle del cliente; 404 si no es su cliente |
| GET | `/api/v1/estrategias` | estrategias de sus clientes (rol COMISIONISTA) |
| POST | `/api/v1/estrategias` | crea una estrategia para un cliente |
| PATCH | `/api/v1/estrategias/{id}` | cambia nombre, descripción o estado |
| GET | `/api/v1/reportes/usuario` | reporte JSON del inversionista autenticado (`desde`, `hasta`, `pagina`, `tamano`) |
| GET | `/api/v1/reportes/comisionista` | reporte JSON de un cliente vigente (`clienteId`, `desde`, `hasta`, `pagina`, `tamano`) |
| GET | `/api/v1/propuestas` | propuestas del cliente o del comisionista (`estado`, `clienteId`) |
| GET | `/api/v1/propuestas/{id}` | detalle con historial; 404 si no es tuya |
| POST | `/api/v1/propuestas` | el comisionista crea una propuesta para su cliente |
| POST | `/api/v1/propuestas/{id}/aprobar` | el cliente la aprueba |
| POST | `/api/v1/propuestas/{id}/rechazar` | el cliente la rechaza con `{motivo}` |
| POST | `/api/v1/propuestas/{id}/firmar` | el comisionista la firma y se crean las órdenes del cliente |

### Simulación de órdenes (SCRUM-37)

`POST /api/v1/ordenes/simulacion` requiere JWT de `INVERSIONISTA` o `COMISIONISTA`.
El cuerpo recibe ticker, lado (`COMPRA`/`VENTA`), tipo (`MARKET`, `LIMIT`, `STOP_LOSS` o
`TAKE_PROFIT`) y cantidad; los comisionistas también envían `inversionistaId` y el backend
valida la asociación vigente. `MARKET` usa el precio de la caché; `LIMIT` requiere
`precioLimite`, mientras que `STOP_LOSS` y `TAKE_PROFIT` requieren `precioStop`. La simulación
de venta compara la cantidad solicitada con la posición disponible (`cantidad -
cantidad_reservada`). El resultado incluye total, porcentaje y desglose de comisión, neto
estimado, fondos o acciones suficientes, estado del mercado y advertencia de antigüedad si
aplica. También informa `zonaHoraria` IANA junto a `proximaApertura` UTC para mostrar la hora local.
La simulación es de solo lectura: consulta saldo y posición, y no crea una orden ni
modifica/reserva saldo. Los parámetros `comision.porcentaje` y
`comision.reparto.plataforma` se leen de `parametro_sistema` con caché breve; se acepta
`comision.porcentaje.<CODIGO_MERCADO>` para sobrescribir el porcentaje global por mercado.
El valor se puede cambiar en caliente con `PUT /api/v1/admin/parametros/{clave}` (rol ADMIN);
la actualización invalida la caché para que la siguiente simulación use el valor nuevo.

### Creación de órdenes (SCRUM-38)

`POST /api/v1/ordenes` requiere JWT de `INVERSIONISTA` o `COMISIONISTA` y el header
`Idempotency-Key` (obligatorio, máximo 80 caracteres; se recortan espacios antes de validarlo).
Acepta los campos `ticker`, `lado`, `tipo` (`MARKET`, `LIMIT`, `STOP_LOSS` o `TAKE_PROFIT`),
`cantidad` y el precio requerido por el tipo. Responde `201` al crear la orden y `200` si repite la
misma solicitud con la misma clave; reutilizar la clave para otro contenido responde
`409 CONFLICTO_IDEMPOTENCIA`.

Las órdenes condicionales requieren `precioStop` y una cotización actual. STOP_LOSS y TAKE_PROFIT
validan la dirección del disparador según lado y tipo. El evaluador consulta periódicamente la
caché de cotizaciones durante el horario del mercado; al cumplirse la condición pasa la orden de
`PENDIENTE` a `ACTIVADA` y guarda el precio observado en `orden_historial_estado` en la misma
transacción. La actualización solo se aplica a órdenes aún pendientes, así que varios ciclos no
generan activaciones duplicadas. El intervalo se configura con
`accionesud.ordenes.condicionales.intervalo-ms` (5 segundos por defecto) y se puede deshabilitar con
`accionesud.ordenes.condicionales.habilitado=false`.
Una solicitud con mercado cerrado responde `409 MERCADO_CERRADO` e incluye
`datos.proximaApertura`; si se reintenta con `confirmarEncolamiento: true`, queda programada
para esa apertura. La respuesta incluye `programadaPara` en UTC, `zonaHoraria` IANA y
`programadaParaLocal`; si una restricción activa todavía no permite calcular la siguiente apertura,
la fecha local queda nula y la cola la reevalúa hasta que se conozca. El estado inicial, historial
y reserva de fondos o acciones se escriben en la misma transacción. En contextos de desarrollo sin JDBC se usa un adaptador en memoria que
solo permite comprobar el flujo y la idempotencia: no reserva activos y no debe usarse para
validar persistencia, reservas o rollback.

```json
{
  "ticker": "AAPL",
  "lado": "COMPRA",
  "tipo": "MARKET",
  "cantidad": 10
}
```

### Órdenes programadas para apertura (SCRUM-41)

Al confirmar `confirmarEncolamiento: true` cuando el mercado está cerrado, la orden conserva su
reserva y se guarda con la próxima apertura calculada usando el horario y la zona IANA configurados
para su mercado. `GET /api/v1/mercados/{codigo}/estado` informa `zonaHoraria` y `proximaApertura`
(instante UTC), de modo que el cliente puede mostrar la apertura en hora local sin suponer la zona.

El scheduler `accionesud.ordenes.programadas.intervalo-ms` (30 segundos por defecto) vuelve a
consultar el estado actual del mercado en cada ciclo; por eso los cambios de horario, feriados o
restricciones actualizan la fecha programada. Al abrir, reclama la orden atómicamente, la envía por
el adaptador configurado y agrega los eventos al historial. El lease de dos minutos evita que dos
instancias la despachen a la vez y permite recuperar una ejecución interrumpida. Los errores
temporales que dejan la orden pendiente conservan la cola con un nuevo intento. Las órdenes en
revisión siguen el reconciliador del proveedor; las canceladas o terminales salen de la cola.

### Consulta, trazabilidad y cancelación de órdenes (SCRUM-39)

Todas las rutas requieren JWT de `INVERSIONISTA` o `COMISIONISTA`. El inversionista consulta sus propias
órdenes; un comisionista debe enviar `inversionistaId` y el backend verifica la relación vigente en cada
solicitud. Una orden de otro inversionista responde `404` para no revelar si existe.

`GET /api/v1/ordenes` admite `estado`, `ticker`, `desde`, `hasta`, `pagina` y `tamano` (por defecto 0 y 20;
máximo 100 por página). La respuesta incluye `contenido`, página, tamaño, total de elementos y páginas, con
orden descendente por fecha de creación e ID. El detalle se obtiene en `GET /{id}`; las ejecuciones y el
historial se consultan en `GET /{id}/transacciones` y `GET /{id}/historial`, también paginados.

`POST /{id}/cancelar` (también disponible como `POST /{id}/cancelacion`) cancela solo órdenes en estado
`PENDIENTE` que todavía no tengan identificador de broker ni fecha de envío. En una sola transacción cambia el estado a `CANCELADA`, libera efectivo o acciones
y agrega el evento al historial con actor y `traceId`. Si el estado ya avanzó o la orden fue enviada al broker,
responde `409 TRANSICION_ORDEN_NO_PERMITIDA` y conserva la reserva; la aplicación solo libera reservas cuando
la cancelación local es segura.

### Perfil y preferencias (SCRUM-22)

Las cuatro rutas requieren un JWT de un usuario con rol `INVERSIONISTA`. El
backend identifica al usuario desde la autenticación; no se recibe un ID de
usuario en la ruta ni en el cuerpo.

`PATCH /api/v1/perfil` actualiza solo los campos enviados. Los campos omitidos
se conservan. Si se envía `mercados: []` o `sectores: []`, se eliminan todos los
intereses de esa categoría. Un mercado o sector inexistente responde
`422 INTERES_NO_VALIDO`; los demás datos inválidos responden
`400 VALIDACION_FALLIDA` con cada problema en `detalles`, como un objeto con
`campo` y `problema`.

`GET /api/v1/perfil/preferencias` no crea filas en la base de datos. Mientras
no se hayan guardado preferencias, responde con estos valores: visualización
`LISTA`, orden del portafolio `VALOR_TOTAL`, orden predeterminado `MARKET`, canal
`EMAIL`, y doble autorización desactivada. Los eventos disponibles aparecen
habilitados por defecto. `TRAILING_STOP` aparece en las opciones, pero
deshabilitado.

`PUT /api/v1/perfil/preferencias` reemplaza el conjunto completo de preferencias.
Acepta canales `EMAIL`, `SMS` o `WHATSAPP` (al menos uno), y eventos
`APERTURA_CIERRE_MERCADO`, `RESUMEN_DIARIO_OPERACIONES` y `ORDEN_EJECUTADA`
(puede ser una lista vacía). No se aceptan elementos nulos. El límite diario,
cuando se especifica, debe ser mayor que cero. Si la doble autorización está
activa, `umbralOrdenGrande` es obligatorio y debe ser un monto positivo con hasta
dos decimales. Una solicitud inválida responde `400 VALIDACION_FALLIDA` y no altera
las preferencias previamente almacenadas.

### Notificaciones (SCRUM-51)

El módulo `notificaciones` consume los eventos de dominio de SCRUM-33 con
`@EventListener` (llegan después del commit; si hay rollback no se notifica) y guarda
una notificación por destinatario en `notificacion` (V13):

| Evento | Tipo | Destinatario |
|---|---|---|
| `OrdenEjecutada` con `completa = true` (una ejecución parcial no notifica) | `ORDEN_EJECUTADA` | titular de la cuenta |
| `OrdenEstadoCambiado` a `CANCELADA` | `ORDEN_CANCELADA` | titular de la cuenta |
| `MovimientoFondosRegistrado` | `MOVIMIENTO_FONDOS` | titular de la cuenta |
| `AlertaPrecioDisparada` | `ALERTA_PRECIO` | usuario de la alerta |
| `PropuestaOrdenesCreada` | `PROPUESTA_ORDENES` | inversionista |
| `AsociacionComisionistaCambiada` | `ASOCIACION_COMISIONISTA` | inversionista y comisionista |
| `SuscripcionActualizada` | `SUSCRIPCION` | usuario |

- **Idempotencia:** el id de la notificación se deriva de (evento, usuario, tipo), así que
  reprocesar un evento no la duplica ni la reenvía.
- **Canales externos:** solo para los tipos del catálogo `evento_notificacion`
  (`APERTURA_CIERRE_MERCADO`, `RESUMEN_DIARIO_OPERACIONES`, `ORDEN_EJECUTADA`) y solo si el
  usuario eligió ese evento en sus preferencias (SCRUM-22). Se crea un envío por cada canal
  elegido (`notificacion_envio`). Los demás tipos solo se muestran en la bandeja.
- **Proveedores:** EMAIL va por SMTP con la misma configuración `MAIL_*` del MFA (en dev,
  Mailpit: `docker compose up -d mailpit` y se ven en http://localhost:8025); remitente
  `NOTIFICACIONES_CORREO_REMITENTE`. Con `NOTIFICACIONES_CANAL_EMAIL=simulado` (perfil test) solo
  se registra en el log. SMS y WHATSAPP siguen **simulados** hasta integrar Twilio. El correo y el
  celular se leen de `usuario`.
- **Reintentos:** un fallo deja el envío `PENDIENTE` con espera exponencial
  (`espera-base-segundos * 2^(intento-1)`); un proceso cada `NOTIFICACIONES_REINTENTO_INTERVALO_MS`
  lo retoma (`FOR UPDATE SKIP LOCKED`, seguro con varias instancias). Al llegar a `max-intentos`
  queda `FALLIDO`. Un rechazo permanente (usuario sin correo, dirección inválida o rechazada por
  el servidor, p. ej. 550) queda `FALLIDO` de inmediato; caída del servidor o error de
  autenticación SMTP se reintentan. Reintentar solo actualiza el envío, nunca crea otra notificación.
- **Bandeja:** `GET /api/v1/notificaciones?tipo=&desde=&leida=&pagina=0&tamano=20` devuelve
  `{contenido:[{id,tipo,titulo,mensaje,leida,creadaEn,referenciaId}],pagina,tamano,totalElementos,totalPaginas}`,
  más recientes primero. `desde` acepta `2026-11-01` (inicio del día UTC) o un instante ISO 8601
  con zona. `tamano` va de 1 a 100. El usuario sale del token: una notificación ajena o inexistente
  responde `404 NO_ENCONTRADO`.

### Auditoría de eventos (SCRUM-42)

`GET /api/v1/auditoria/eventos?desde=&hasta=&tipo=&referenciaId=&pagina=0&tamano=20`
(alias `/auditoria/eventos`) devuelve, solo para el rol `LEGAL`:
`{contenido:[{id,tipo,actorId,referenciaId,fecha,traceId}],pagina,tamano,totalElementos,totalPaginas}`,
más recientes primero (`ocurrido_en DESC, id DESC`). `tipo` es la `accion`, `referenciaId` es la
`entidad_id` y `fecha` es `ocurrido_en`.

- `tipo` y `referenciaId` son filtros exactos y opcionales. `actorId` y `referenciaId` se incluyen
  aunque sean `null` (procesos del sistema o eventos sin entidad).
- `desde` y `hasta` son días `YYYY-MM-DD` en UTC y ambos extremos son inclusivos (`hasta` abarca
  el final de ese día). Si `desde` es posterior a `hasta`, responde `400 VALIDACION_FALLIDA`.
- `pagina` empieza en 0 y `tamano` va de 1 a 100. La tabla `auditoria_evento` sigue siendo
  append-only: el endpoint solo lee.

### Saldo, depósitos y retiros (SCRUM-25 y SCRUM-46)

El saldo vive en `cuenta_corretaje` y cada movimiento en `movimiento_fondos` (V14). El usuario
sale del token: nadie consulta ni opera una cuenta ajena. Un usuario sin cuenta (p. ej. un
comisionista) recibe `404 NO_ENCONTRADO` en el saldo.

- **Saldo inicial simulado:** la primera vez que se usa una cuenta sin movimientos se le aplica
  `ACCIONESUD_SALDO_INICIAL_SIMULADO` (100000.00) como un depósito, que aparece en el historial.
- **Depósito y retiro:** `POST /api/v1/cuenta/depositos` y `POST /api/v1/cuenta/retiros` con
  `{"monto": "500.00"}` (número o texto, mayor que 0, hasta 2 decimales, tope 1000000.00) y el
  encabezado `Idempotency-Key` (obligatorio, hasta 60 caracteres, única por cuenta). Solo el
  titular (rol `INVERSIONISTA`) opera su cuenta. Responden `201` con
  `{movimiento:{id,tipo,estado,monto,moneda,creadoEn,completadoEn,traceId},saldo:{disponible,reservado,total}}`.
- **Retiro sin fondos:** `422 FONDOS_INSUFICIENTES`; el saldo no cambia y el intento queda
  registrado como `FALLIDO` con su traceId (y en la auditoría como `RECHAZADO`).
- **Idempotencia:** repetir la clave con el mismo tipo y monto responde `200` con el movimiento
  original y `Idempotent-Replayed: true`, sin aplicarlo otra vez; con otros datos responde
  `409 CONFLICTO_IDEMPOTENCIA`.
- **Concurrencia:** el débito es un único `UPDATE ... WHERE saldo_disponible >= monto`, así que
  dos retiros simultáneos nunca dejan el saldo negativo ni pierden una actualización.
- **Historial:** `GET /api/v1/cuenta/movimientos?tipo=&pagina=0&tamano=20` (más recientes
  primero; `tipo` = `DEPOSITO`, `RETIRO`, …). Un `COMISIONISTA` puede consultar el de un cliente
  con relación vigente pasando `inversionistaId`.
- Cada depósito o retiro aplicado se audita y publica `MovimientoFondosRegistrado`, que crea la
  notificación `MOVIMIENTO_FONDOS` en la bandeja del titular (SCRUM-51). **Excepción:** el saldo
  inicial simulado se registra en `movimiento_fondos` y se audita como `SALDO_INICIAL`, pero no
  publica el evento, para no notificarle al usuario un depósito que él no hizo.
- El usuario demo de `dev` se crea con su perfil de inversionista y su cuenta de corretaje.

#### Recarga con pasarela (Stripe Checkout)

Además del depósito simulado, el titular puede recargar pagando con tarjeta en Stripe (modo prueba
en desarrollo). El saldo **solo** se acredita cuando Stripe lo confirma por webhook firmado, nunca
porque el navegador vuelva a la página de éxito.

1. `POST /api/v1/cuenta/recargas` (rol `INVERSIONISTA`, `Idempotency-Key`, `{"monto": "500.00"}`,
   mínimo 0.50) registra un `DEPOSITO` en estado `PENDIENTE` sin tocar el saldo, crea la sesión en
   Stripe y responde `201` con `{movimiento, urlPago}`. El frontend redirige a `urlPago`. Repetir la
   clave devuelve la misma sesión mientras siga abierta.
2. El usuario paga en la página de Stripe (tarjeta de prueba `4242 4242 4242 4242`, cualquier fecha
   futura y CVC) y vuelve a `PAGOS_URL_EXITO` con `?movimiento=<id>`.
3. Stripe llama a `POST /api/v1/pagos/stripe/webhook` (público, sin JWT). Se verifica
   `Stripe-Signature` (HMAC-SHA256 con `STRIPE_WEBHOOK_SECRET`, máximo 5 minutos de antigüedad);
   sin firma válida responde `400` y no toca nada.
   - `checkout.session.completed` pagado (o `async_payment_succeeded`): el depósito pasa a
     `COMPLETADO`, se acredita el saldo, se audita y se publica `MovimientoFondosRegistrado`.
   - `checkout.session.expired` (o `async_payment_failed`): el depósito pasa a `CANCELADO`.
   - Cada evento se procesa una vez (`evento_pago_procesado`) y el paso desde `PENDIENTE` es
     condicional: avisos repetidos o simultáneos no acreditan dos veces. Si la sesión o el monto
     cobrado no coinciden con el depósito, no se acredita y queda en la auditoría como `RECHAZADO`.

Errores de la API de Stripe (según su [guía de errores](https://docs.stripe.com/api/errors)): se
reintenta hasta 2 veces, con la misma `Idempotency-Key` y espera exponencial (0.5 s, 1 s), solo lo
que es seguro repetir: error de conexión o tiempo de espera, `429` y un `409` por solicitud
concurrente. No se reintentan `400`, `401`, `403`, `404`, `5xx` ni ningún `idempotency_error`, aunque venga con `429` (Stripe
guarda la respuesta `500` de esa clave). En el log queda `type`, `code`, `param` y el `Request-Id`
de Stripe; un `401`/`403` se registra como error de configuración de la clave. Si al final Stripe
no respondió, la recarga responde `502 PASARELA_NO_DISPONIBLE` y el depósito queda `FALLIDO`:
como el usuario nunca recibió la página de pago, no hay cobro que conciliar. Sin `PAGOS_PASARELA=stripe` (perfil test, CI) responde `503 PASARELA_NO_CONFIGURADA`.

**Configurarla en local:** en el `.env` (no se versiona) poner `PAGOS_PASARELA=stripe`,
`STRIPE_SECRET_KEY` (clave **de prueba** `sk_test_…`, o mejor una restringida `rk_test_…` con
permiso de escritura solo sobre *Checkout Sessions*) y `STRIPE_WEBHOOK_SECRET`. Para recibir los
webhooks en local, con el [Stripe CLI](https://docs.stripe.com/stripe-cli):

```bash
stripe listen --forward-to localhost:8080/api/v1/pagos/stripe/webhook
```

El comando imprime el `whsec_…` que va en `STRIPE_WEBHOOK_SECRET` (si el backend corre en otro
puerto, cambiarlo en la URL).

### Suscripción premium (SCRUM-54)

El módulo `suscripciones` cobra el plan premium con Stripe Checkout en modo `subscription`, sobre
`plan_suscripcion`, `suscripcion`, `pago_suscripcion` y `evento_pago_procesado` (V14) y la columna
`suscripcion.sesion_pago_id` (V19). Usa el mismo interruptor y las mismas claves de las recargas
(`PAGOS_PASARELA=stripe`, `STRIPE_SECRET_KEY`); sin ellos, pagar responde `503 PASARELA_NO_CONFIGURADA`.

- **Pagar:** `POST /api/v1/suscripciones/checkout {"planId": "MENSUAL" | "ANUAL"}` crea la
  suscripción `PENDIENTE` y la sesión de Checkout (precio con `price_data` y `recurring`, así que no
  hay que crear productos en Stripe; `Idempotency-Key = suscripcion-<id>`). Responde 201
  `{suscripcion, urlPago, expiraEn}` y el front redirige a `urlPago`. Repetir con el mismo plan
  retoma la sesión abierta; otro plan cancela la pendiente anterior. Con una `ACTIVA` responde
  `409 SUSCRIPCION_ACTIVA`; si la sesión ya se pagó y falta el aviso, `409 PAGO_EN_PROCESO`; si
  Stripe falla, `502 PASARELA_NO_DISPONIBLE`. La fila `PENDIENTE` se guarda (y se audita) solo
  después de que Stripe crea la sesión, así que un fallo al crearla no deja una pendiente huérfana.
  Al retomar una pendiente, solo una sesión vencida o inexistente en Stripe (`404 resource_missing`)
  se descarta para empezar otra; un error transitorio al consultarla responde `502` sin cancelar
  nada, porque la sesión podría estar pagada.
- **Webhook:** `POST /api/v1/suscripciones/stripe/webhook` verifica `Stripe-Signature` con
  `STRIPE_WEBHOOK_SECRET_SUSCRIPCIONES` (vacío = `STRIPE_WEBHOOK_SECRET`, que es lo que pasa con
  `stripe listen`). En el panel de Stripe se registra como otro endpoint con los eventos
  `checkout.session.completed`, `checkout.session.expired`, `invoice.paid`,
  `invoice.payment_failed`, `customer.subscription.updated` y `customer.subscription.deleted`. En
  local: `stripe listen --forward-to localhost:8080/api/v1/suscripciones/stripe/webhook`.

  | Aviso | Efecto |
  |---|---|
  | `checkout.session.completed` pagado | `PENDIENTE → ACTIVA` y registra el pago |
  | `invoice.paid` | registra el pago (primer cobro o renovación) y el fin del periodo |
  | `invoice.payment_failed` | registra el pago `RECHAZADO` |
  | `customer.subscription.updated` | `past_due`/`unpaid` → `VENCIDA`; `active` → `ACTIVA` |
  | `customer.subscription.deleted` | `CANCELADA` |
  | `checkout.session.expired` | la `PENDIENTE` de esa sesión pasa a `CANCELADA` |

  Las sesiones de recarga (modo `payment`) se ignoran.
- **Idempotencia:** cada aviso se registra en `evento_pago_procesado` (proveedor
  `STRIPE_SUSCRIPCIONES`, aparte de las recargas) en la misma transacción que sus efectos, y cada
  pago tiene `referencia_proveedor` única (la factura). Un aviso repetido responde 200 `REPETIDO`
  sin tocar nada, y la factura del checkout y su `invoice.paid` son un solo pago. `CANCELADA` es
  terminal: un aviso atrasado no la reactiva.
- **Cancelar:** `DELETE /api/v1/suscripciones/actual` cancela primero en Stripe
  (`DELETE /v1/subscriptions/{id}`); si Stripe falla no cambia nada. Una pendiente se cancela y su
  sesión se cierra.
- **Acceso premium:** con `PREMIUM_ADAPTADOR=jdbc`, `AccesoPremiumPort` responde PREMIUM a quien
  tiene una suscripción `ACTIVA`; las funciones premium (watchlist, alertas) solo usan ese puerto.
  En el perfil `test` sigue el adaptador simulado.
- **Auditoría y avisos:** cada cambio de estado queda en `auditoria_evento` (entidad
  `SUSCRIPCION`, `SUSCRIPCION_ACTIVA`, `_VENCIDA`, `_CANCELADA`, `_PAGO_APROBADO`, ...) y publica
  `SuscripcionActualizada`, que notifica al usuario.
- **Pruebas:** la API de Stripe se simula con WireMock y los avisos se firman en la prueba; no se
  usan credenciales reales.

### Watchlist y alertas de precio (SCRUM-55)

El módulo `seguimiento` usa `lista_observacion_item` y `alerta_precio` (V14), más la columna
`lista_observacion_item.activa` y el índice único `uq_alerta_precio_regla` (V20). Todo exige
premium por `AccesoPremiumPort`: sin suscripción activa responde `403 FUNCION_PREMIUM`.

- **Propiedad:** el usuario sale del token y solo ve y cambia lo suyo. Una alerta ajena o
  inexistente responde `404 ALERTA_NO_ENCONTRADA`; un ticker que no está en su watchlist,
  `404 ELEMENTO_NO_ENCONTRADO`.
- **Watchlist:** `POST {ticker}` (201, solo acciones del catálogo), `DELETE /{ticker}` elimina sin
  borrar y `PATCH /{ticker} {activa: true}` reactiva. Repetir una acción activa responde
  `409 ELEMENTO_ACTIVO`; una eliminada, `409 ELEMENTO_ELIMINADO` (hay que reactivarla). El `id`
  de cada elemento es su ticker.
- **Alertas:** `POST {ticker, condicion: POR_ENCIMA | POR_DEBAJO, precioObjetivo}` (hasta 4
  decimales). La misma regla no se repite: `409 ALERTA_ACTIVA` o `409 ALERTA_INACTIVA` (hay que
  reactivarla). `VARIACION_DIARIA` existe en el esquema pero no se ofrece todavía: la cotización en
  caché no trae el cierre anterior. Crear, desactivar y reactivar se audita.
- **Evaluación:** cada `ALERTAS_INTERVALO_MS` (15 s) se revisan las alertas activas con la
  cotización en caché (nunca se llama al proveedor). No se dispara con un dato desactualizado ni
  para un usuario que dejó de ser premium. Una alerta cumplida se desactiva en el mismo `UPDATE`
  que guarda `ultima_activacion_en`, y solo quien logra ese cambio avisa: no hay avisos duplicados
  aunque el precio siga sobre el umbral o corran varias instancias. Para volver a recibirla, se
  reactiva. Cada disparo queda en `auditoria_evento` (`ALERTA_PRECIO_DISPARADA`, con precio y
  `traceId`) y publica `AlertaPrecioDisparada`, que crea la notificación `ALERTA_PRECIO`.
  `ALERTAS_EVALUADOR_HABILITADO=false` lo apaga.

### Comisionistas (SCRUM-52)

El módulo `comisionistas` administra la relación inversionista–comisionista sobre las tablas
`comisionista`, `asignacion_comisionista` y `estrategia_cliente` (V14). Cada inversionista
tiene como máximo un comisionista vigente (`finalizada_en IS NULL`, índice único).

- **Asignar y cambiar:** `PUT /api/v1/perfil/comisionista {"comisionistaId": "..."}` (rol
  INVERSIONISTA). Solo se asigna un comisionista con `activo = true`, usuario `ACTIVO` y
  certificación vigente hoy (`certificado_desde <= hoy <= certificado_hasta`, o sin fecha de
  fin); si no, `422 COMISIONISTA_NO_HABILITADO`. Un comisionista inexistente responde
  `404 COMISIONISTA_NO_ENCONTRADO`. Si ya tenía otro, la relación anterior se finaliza y la nueva
  se crea en la misma transacción (se bloquea la fila del inversionista). Repetir con el
  comisionista vigente no cambia nada. Responde
  `{id, comisionista: {id, nombre, entidadCertificadora, certificadoHasta}, asignadaEn}`.
- **Terminar:** `DELETE /api/v1/perfil/comisionista` responde 204, también si no había relación.
- **Auditoría y avisos:** cada asignación y cada finalización quedan en `auditoria_evento`
  (`ASOCIACION_COMISIONISTA_ASIGNADA` / `_FINALIZADA`, entidad `ASIGNACION_COMISIONISTA`, con
  inversionista, comisionista, comisionista anterior o motivo, y `traceId`) y publican
  `AsociacionComisionistaCambiada` (`ASIGNADA` o `FINALIZADA`), que notifica al inversionista y
  al comisionista. Un cambio de comisionista produce una finalización y una asignación.
- **Acceso a clientes:** `AccesoComisionistaPort` usa ahora `asignacion_comisionista`
  (`COMISIONISTAS_ADAPTADOR=jdbc`; en el perfil `test` sigue en memoria). Un comisionista solo
  ve u opera a un cliente con relación vigente y mientras siga activo y certificado; en otro caso
  `403 ACCESO_DENEGADO`. Para repartir la comisión (`comisionistaVigenteDe`) basta la relación.
- **Clientes:** `GET /api/v1/clientes?pagina=0&tamano=20` y `GET /api/v1/clientes/{id}` (rol
  COMISIONISTA) devuelven `{id, nombre, correo, nivelExperiencia, nivelRiesgo, asociadoDesde}`.
  Un cliente inexistente o de otro comisionista responde `404 CLIENTE_NO_ENCONTRADO`, sin revelar
  cuál de los dos casos es.
- **Estrategias:** pertenecen a la relación con un cliente. `POST /api/v1/estrategias
  {clienteId, nombre, descripcion?}` (201), `PATCH /api/v1/estrategias/{id} {nombre?,
  descripcion?, estado?}` y `GET /api/v1/estrategias?clienteId=&estado=ACTIVA|ARCHIVADA`. No se
  borran: se archivan. El nombre es único dentro de la relación vigente con ese cliente
  (`409 ESTRATEGIA_DUPLICADA`; `UNIQUE (asignacion_id, nombre)` de V14): si el cliente cambia de
  comisionista, la nueva relación empieza sin estrategias y puede reutilizar el nombre. Cuando la
  relación termina dejan de ser visibles para ese comisionista (`404 ESTRATEGIA_NO_ENCONTRADA`).
  Crear y modificar también se audita (`ESTRATEGIA_CREADA` / `ESTRATEGIA_ACTUALIZADA`).
- **Comisionista no habilitado:** si el comisionista queda inactivo, su usuario deja de estar
  `ACTIVO` o su certificación vence, sus endpoints de clientes y estrategias responden
  `403 ACCESO_DENEGADO` (mismo criterio que `AccesoComisionistaPort`). Repetir con `PUT` la
  asociación que ya está vigente no cambia nada y responde `200`, aunque la certificación haya
  vencido después; asociarse a un comisionista no habilitado sí responde
  `422 COMISIONISTA_NO_HABILITADO`.

### Propuestas de órdenes (SCRUM-53)

El módulo `propuestas` usa `propuesta_orden` y `propuesta_orden_item` (V14), ajustadas en V21: la
propuesta pertenece a la relación vigente (`asignacion_id`), la estrategia es opcional y se agregan
título, nota, motivo de rechazo, fecha de firma y `propuesta_orden_historial`.

- **Ciclo de vida:** `PENDIENTE_APROBACION → APROBADA → FIRMADA`, o `RECHAZADA` / `VENCIDA`. Una
  acción que no corresponde al estado responde `409 TRANSICION_INVALIDA`; sobre una vencida,
  `409 PROPUESTA_VENCIDA`.
- **Crear (COMISIONISTA):** `POST /api/v1/propuestas {clienteId, titulo, nota?, estrategiaId?,
  ordenes: [{ticker, lado, tipo, cantidad, precioLimite?}], venceEn}` responde 201 con el
  historial. Solo para un cliente con relación vigente (si no, `404 CLIENTE_NO_ENCONTRADO`) y con el
  comisionista activo y certificado (`403 ACCESO_DENEGADO`). Título de 3 a 80 caracteres, nota hasta
  500, de 1 a 10 órdenes MARKET o LIMIT de acciones del catálogo y `venceEn` futuro, como máximo a
  30 días. La estrategia debe estar activa y ser de esa relación. Los errores vienen por campo
  (`ordenes[1].precioLimite`, ...).
- **Aprobar o rechazar (INVERSIONISTA):** solo el cliente de la propuesta; para cualquier otro es
  `404 PROPUESTA_NO_ENCONTRADA`. Rechazar exige `{motivo}` de 3 a 300 caracteres. Si la relación con
  el comisionista ya terminó, no se puede aprobar.
- **Firmar (COMISIONISTA):** solo una propuesta `APROBADA`. Crea las órdenes a nombre del cliente
  con el mismo flujo de `POST /api/v1/ordenes` (simulación, reserva de fondos o acciones,
  `comisionista_id`), una por orden de la propuesta y con la clave idempotente
  `propuesta-<id de la orden en la propuesta>`. Todo va en una transacción: si una orden falla
  (fondos, acciones, proveedor), no se crea ninguna, la propuesta sigue `APROBADA` y se responde el
  error de la orden. Con el mercado cerrado, las órdenes quedan encoladas para la apertura.
- **Sin doble proceso:** cada transición bloquea la fila de la propuesta (`FOR UPDATE`). Repetir la
  firma, o dos firmas a la vez, responde 200 con las mismas órdenes y no crea otras.
- **Vencimiento:** cada `accionesud.propuestas.vencimiento.intervalo-ms` (60 s) un job marca
  `VENCIDA` las vigentes cuya fecha pasó (`FOR UPDATE SKIP LOCKED`, hasta
  `maximo-por-ciclo`). Mientras tanto las consultas ya las muestran como `VENCIDA`, y una acción
  sobre ellas las marca en ese momento antes de responder 409.
  `accionesud.propuestas.vencimiento.habilitado=false` apaga el job.
- **Historial y auditoría:** cada cambio queda en `propuesta_orden_historial` (actor
  `COMISIONISTA`, `INVERSIONISTA` o `SISTEMA`), que el detalle devuelve como `historial`, y en
  `auditoria_evento` (entidad `PROPUESTA_ORDEN`, `PROPUESTA_CREADA`, `_APROBADA`, `_RECHAZADA`,
  `_FIRMADA` con los ids de las órdenes, `_VENCIDA`) con `traceId`, en la misma transacción.
- **Visibilidad:** el cliente ve todas sus propuestas; el comisionista, solo las de relaciones
  vigentes. El listado acepta `estado` (estado efectivo), `clienteId` (comisionista), `pagina` y
  `tamano`.


## Datos de mercado con cache (SCRUM-24)

Los usuarios nunca consultan a Alpaca. Un unico actualizador programado
(`ActualizadorCotizacionesScheduler`) hace **una** consulta agrupada de los 10
tickers de EE. UU. (`/v2/stocks/snapshots?symbols=...&feed=iex`) cada 5 s con el
mercado abierto (12 llamadas/min) a traves de `DatosMercadoPort` →
`AdaptadorAlpacaDatos`, y guarda el resultado en Redis (un HASH por ticker:
`accionesud:cotizacion:<TICKER>` con `precio, bid, ask, spread, volumen,
actualizadoEn, fuente`). Los endpoints leen siempre de la cache:

| Metodo | Ruta | Descripcion |
|---|---|---|
| GET | `/api/v1/acciones?mercado=&sector=&q=&pagina=0&tamano=20` | listado paginado con filtros |
| GET | `/api/v1/acciones/{ticker}` | detalle con la ultima cotizacion en cache |
| GET | `/api/v1/acciones/{ticker}/cotizacion` | cotizacion; 502 `PROVEEDOR_NO_DISPONIBLE` si nunca hubo dato |

LSE, TSE y ASX usan una segunda fuente (`AdaptadorInternacionalDatos`) con la
cadena de SCRUM-23: Alpha Vantage (primario) → Finnhub → Polygon. Como esos
proveedores cotizan un simbolo por llamada y sus planes gratuitos son muy
limitados, el actualizador internacional corre cada 60 s y consulta el ticker que
lleva mas tiempo sin actualizarse (con mercado cerrado solo precarga los que aun
no tienen dato). Los sufijos de simbolo por bolsa son configurables
(`accionesud.mercados.cotizaciones.internacional.sufijos`).

- Dato de EE. UU. con mas de 15 s → `desactualizada: true` y advertencia `DATO_DESACTUALIZADO`.
  Internacionales: umbral `COTIZACIONES_INTERNACIONAL_UMBRAL_SEGUNDOS` (1800 s).
  La respuesta incluye `umbralAntiguedadSegundos` para que el frontend use el mismo valor.
- Si el proveedor de un mercado falla se sirve el ultimo dato con advertencia `PROVEEDOR_NO_DISPONIBLE`.
- El 502 incluye `Retry-After` (y `datos.reintentarEnSegundos`) con el intervalo del actualizador
  del mercado de la accion: `COTIZACIONES_INTERVALO_MS` para NYSE/NASDAQ (5 s) y
  `COTIZACIONES_INTERNACIONAL_INTERVALO_MS` para LSE/TSE/ASX (60 s).
- Limitador de cuota por proveedor (Token Bucket + ventana movil): tope de diseno
  60 % del plan. Alpaca: 60 % de 200/min = 120/min. Alpha Vantage: 60 % de 5/min y
  de 25/dia. Finnhub: 60 % de 60/min. Polygon: 60 % de 5/min. Si se intenta superar,
  se rechaza la llamada (en internacionales se pasa al siguiente proveedor) y se
  registra un log `ERROR` con el marcador `ALARMA_CUOTA_<PROVEEDOR>`.
- Si Redis no responde, la lectura usa una copia local en memoria.

```bash
docker compose up -d redis
```

## Trazabilidad

Todas las peticiones aceptan el header `X-Trace-Id`.

- Si el header contiene un UUID valido, se reutiliza.
- Si no existe o no es un UUID valido, se genera uno nuevo.
- El valor se guarda en el MDC de logs con la clave `traceId`.
- El valor se devuelve siempre en la respuesta con el header `X-Trace-Id`.
- Los logs de la peticion y el cuerpo de error usan el mismo `traceId`.

## Contrato de errores

Cualquier error 400, 401, 403, 404 o 500 devuelve el siguiente cuerpo:

```json
{
  "timestamp": "2026-11-08T18:00:00Z",
  "status": 404,
  "codigo": "NO_ENCONTRADO",
  "mensaje": "No se encontro el recurso solicitado",
  "traceId": "123e4567-e89b-12d3-a456-426614174000",
  "ruta": "/api/v1/no-existe",
  "detalles": [],
  "datos": {}
}
```

`detalles` y `datos` siempre estan presentes, aunque esten vacios. Cada elemento
de `detalles` es un objeto con `campo` y `problema`; `campo` se omite para errores
generales. Los errores 500 no exponen stacktrace ni mensajes internos. Las
validaciones responden `400 VALIDACION_FALLIDA`; las rutas inexistentes usan
`404 NO_ENCONTRADO`. Los recursos de dominio pueden devolver códigos más
específicos, como `PERFIL_NO_ENCONTRADO`.

## Seguridad

La API es stateless y usa JWT firmados con HS256. El login nunca emite tokens
directamente: primero envía un código MFA de 6 dígitos y solo después de
verificarlo entrega access y refresh tokens. El refresh token rota en cada uso
y su reutilización revoca toda la familia de tokens.

Rutas publicas:

- `/actuator/health/**`
- `/actuator/info`
- `/v3/api-docs/**`
- `/swagger-ui/**`
- `/swagger-ui.html`
- `/error`
- `/api/v1/auth/registro`
- `/api/v1/auth/login`
- `/api/v1/auth/mfa/**`
- `/api/v1/auth/refresh`

El resto requiere `Authorization: Bearer <accessToken>`. La ruta
`/api/v1/admin/**` requiere rol `ADMIN`.

El login limita los intentos fallidos por correo e IP (`AUTH_LOGIN_MAX_FALLOS`, 5) y por cuenta desde
cualquier IP (`AUTH_LOGIN_MAX_FALLOS_CUENTA`, 20) en la misma ventana. La IP es la de la conexión: no se
lee `X-Forwarded-For` directamente; en `staging` y `prod` Tomcat la resuelve con
`server.forward-headers-strategy=native`, que solo acepta ese header de proxies internos. Las pruebas de
seguridad, resiliencia y carga de SCRUM-58 y sus resultados están en
`docs/pruebas/SCRUM-58-carga-seguridad-resiliencia.md`.

En el perfil `dev` se crea el usuario demo
`inversionista@accionesud.local` con clave `Clave123!` (configurable con
`AUTH_DEMO_CORREO` y `AUTH_DEMO_CLAVE`, y desactivable con
`accionesud.auth.demo.habilitado=false`). En `test` y `prod` no se crea: el
inicializador exige el perfil `dev` y la propiedad habilitada. Los códigos MFA se envían
a Mailpit en `http://localhost:8025`.

## Variables de entorno

Copiar `.env.example` y ajustar los valores locales. En `staging` y `prod` no se
deben versionar secretos: `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` y
`AUTH_JWT_SECRET` (minimo 32 caracteres) son obligatorios y no tienen valor por
defecto; `ACCIONESUD_CORS_ALLOWED_ORIGINS` tambien lo es en `staging`. `.env.example`
incluye todas las variables referenciadas en `application*.yml`.

La aplicación emite logs JSON a stdout en todos los perfiles. `ACCIONESUD_ENVIRONMENT`
identifica `dev`, `staging`, `prod` o `test`; los tres últimos perfiles fijan su valor
por defecto al mismo nombre y rechazan una discrepancia. Los fallos de proveedor, cuota
y scheduler llevan eventos categóricos con `traceId`, sin URLs, cuerpos, mensajes
externos ni excepciones. El collector, sus destinos, alarmas y período de retención se
configuran fuera del repositorio por ambiente. Para ejecutar Maven con el perfil `dev`:

```bash
ACCIONESUD_ENVIRONMENT=dev ./mvnw -B clean verify
```

La suite local valida emisión y redacción; no acredita ingestión, notificaciones ni
retención del collector. Estos puntos requieren la aceptación externa descrita en
`docs/adr/SCRUM-56-ejecucion.md`.

## Base de datos local

```bash
docker compose up -d      # PostgreSQL, Redis y Mailpit
./mvnw spring-boot:run    # Flyway aplica las migraciones al arrancar
docker compose down -v    # reinicia la base desde cero
```

Las migraciones están en `src/main/resources/db/migration`. No se edita una
migración ya fusionada: se crea una nueva. Las pruebas de integración usan una
base PostgreSQL controlada con Testcontainers (ver sección "Pruebas"), no este
servicio local.

## Ramas y commits

Se usa GitHub Flow:

- `main` es la unica rama de larga duracion y esta protegida.
- Cada cambio entra por una rama corta y un Pull Request.
- Nombres de rama: `feature/SCRUM-XX-slug`, `fix/SCRUM-XX-slug`,
  `chore/SCRUM-XX-slug`, `docs/SCRUM-XX-slug`, `test/SCRUM-XX-slug`.
- Commits con Conventional Commits y clave Jira, por ejemplo:
  `feat(architecture): crea estructura hexagonal [SCRUM-17]`.
- Ver `CONTRIBUTING.md` para el flujo completo.
