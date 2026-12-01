# SCRUM-58: pruebas de carga, seguridad y resiliencia

Todo corre contra el entorno de pruebas: PostgreSQL en Testcontainers y la app levantada con el
perfil `dev`. Nada apunta a producción ni a servicios reales; Alpaca y la cotización se simulan, y
Redis, SMTP y Stripe se dejan caídos a propósito donde el escenario lo pide. Las cuatro clases están
en la lista que el CI exige que se ejecuten.

```powershell
.\mvnw.cmd -B clean verify
```

Para repetir la carga con más volumen:

```powershell
.\mvnw.cmd -B test "-Dtest=CargaPostgresIntegrationTest" "-DargLine=-Dcarga.inversionistas=150 -Dcarga.hilos=32"
```

El resultado de cada corrida queda en `target/carga/resultados.md`.

## Escenarios

### Seguridad (`SeguridadEndpointsPostgresIntegrationTest`)

- Recorre todos los endpoints registrados en la app (más de 50) sin token y con los cinco roles.
  Todo lo privado responde 401 sin token, nada responde 500 con ningún rol (solo se aceptan 502/503
  donde el endpoint depende de un proveedor externo que no está configurado) y solo `ADMIN` entra a
  `/api/v1/admin/**`. Si alguien agrega un endpoint y olvida protegerlo, esta prueba falla.
- Tokens: se rechazan con 401 el token con el rol cambiado en el payload, `alg=none`, el firmado
  con otra llave, el vencido, el de otro emisor y uno que no es JWT.
- Fuerza bruta en el login: cambiar `X-Forwarded-For` en cada intento no salta el límite, y un
  ataque contra una cuenta desde muchas IPs también se detiene (429).
- Entradas maliciosas: inyección SQL en la búsqueda de acciones, rutas con `'--` o `../` y ids
  inválidos no rompen nada (2xx o 4xx), y un error interno no devuelve el stack trace.
- Las respuestas traen `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` y
  `Cache-Control: no-store`.

### Resiliencia

`ServiciosPerifericosCaidosPostgresIntegrationTest` levanta la app sin Redis, sin SMTP, sin
proveedores de mercado, sin Stripe y con un consumidor de eventos que siempre falla:

- Depósitos y retiros se hacen y el saldo cuadra; el aviso llega a la campana igual.
- Saldo, movimientos, perfil, portafolio, catálogo, notificaciones, planes y mercados responden 200.
- Sin cotización, la consulta de precio responde 502 `PROVEEDOR_NO_DISPONIBLE` y crear una orden
  responde 422 con el mismo código, sin reservar fondos ni crear la orden.
- Recargas y suscripciones con Stripe responden 503 y no tocan el saldo.

`AlpacaCaidoPostgresIntegrationTest` levanta la app con el broker de Alpaca apuntando a un puerto
cerrado:

- Crear órdenes y consultar la cuenta no dependen de Alpaca.
- Un envío fallido deja la orden en revisión o fallida, nunca como enviada, y repetirlo no la
  duplica.
- La reconciliación corre sin errores aunque haya órdenes creadas por la API mezcladas con las de
  Alpaca, no toca las órdenes locales que nunca se enviaron (aunque tengan el `client_order_id` que
  puso V16) y sí sigue revisando los envíos inciertos.

Lo demás de resiliencia ya estaba cubierto por pruebas de cada módulo: timeouts, 5xx, 429 y
reconciliación sin duplicar en `AlpacaOrdenesWireMockTest`; reintentos de notificaciones en
`NotificacionesServiceTest` y `NotificacionesPostgresIntegrationTest`; alta con Alpaca caído en
`RegistroIntegrationTest`; caída del proveedor de mercado y cuotas en `CotizacionesServiceTest`.

### Carga (`CargaPostgresIntegrationTest`)

Varios inversionistas operan a la vez. Cada uno crea 4 órdenes (cada una se manda dos veces al
mismo tiempo con la misma clave, como un cliente que reintenta), hace 3 depósitos y 2 retiros, y
consulta saldo, portafolio, notificaciones y catálogo. La prueba exige cero respuestas 5xx, que
ninguna orden se duplique, que el saldo de cada cuenta cuadre (disponible + reservado = inicial +
depósitos − retiros) y un p95 por debajo de 3 s. En el CI corre con 40 inversionistas y 24 hilos.

Resultados en local (Windows, Docker Desktop, pool de 10 conexiones):

| Corrida | Solicitudes | Tiempo | 5xx | p50 | p95 | máx |
|---|---|---|---|---|---|---|
| 30 inversionistas, 16 hilos | 510 | 1,2 s | 0 | 22 ms | 147 ms | 704 ms |
| 150 inversionistas, 32 hilos, antes de corregir | 2.550 | 274 s | 128 | 56 ms | 30.035 ms | 60.077 ms |
| 150 inversionistas, 32 hilos, después de corregir | 2.550 | 3,3 s | 0 | 30 ms | 80 ms | 876 ms |

Detalle de la última corrida:

| Operación | Solicitudes | p50 ms | p95 ms | máx ms |
|---|---|---|---|---|
| catálogo | 150 | 5 | 686 | 876 |
| crear orden | 1200 | 29 | 59 | 350 |
| depósito | 450 | 48 | 88 | 199 |
| notificaciones | 150 | 17 | 45 | 131 |
| portafolio | 150 | 1 | 5 | 126 |
| retiro | 300 | 46 | 80 | 198 |
| saldo | 150 | 13 | 48 | 126 |

## Hallazgos

| # | Severidad | Hallazgo | Estado |
|---|---|---|---|
| 1 | Alta | El límite de intentos de login se saltaba cambiando `X-Forwarded-For` o atacando desde varias IPs | Corregido |
| 2 | Alta | Con 10 o más operaciones simultáneas el pool de conexiones se agotaba y la app se congelaba 30 s | Corregido |
| 3 | Alta | Una orden creada por la API trababa la reconciliación de todas las órdenes de Alpaca | Corregido |
| 4 | Media | Si un consumidor de eventos fallaba, los demás no recibían el evento (se perdían notificaciones) | Corregido |
| 5 | Baja | Con un rol equivocado, varios endpoints responden 400 en vez de 403 | Documentado |
| 6 | Baja | Sin cotización, consultar el precio da 502 y crear la orden da 422 con el mismo código | Documentado |

1. **Fuerza bruta en el login.** El conteo de fallos filtraba por correo e IP, y la IP salía de
   `X-Forwarded-For` tal como lo manda el cliente. Ahora la IP es la de la conexión (en `staging` y
   `prod` Tomcat la resuelve con `server.forward-headers-strategy=native`, que solo confía en
   proxies internos) y además hay un tope por cuenta desde cualquier IP
   (`AUTH_LOGIN_MAX_FALLOS_CUENTA`, 20 por ventana). Las dos pruebas de fuerza bruta fallan sin la
   corrección.
2. **Pool de conexiones agotado.** Los eventos se entregaban en el `afterCommit`, cuando el hilo
   todavía tiene su conexión, y las notificaciones abren ahí una transacción nueva
   (`REQUIRES_NEW`), o sea una segunda conexión. Con tantas operaciones a la vez como conexiones
   hay en el pool, todos los hilos quedaban esperando la segunda. Ahora la transacción exterior de
   `TransaccionSpringAdapter` entrega los eventos cuando ya devolvió la conexión
   (`EntregasPendientes`); las notificaciones siguen saliendo antes de responder.
3. **Reconciliación trabada.** `pendientesDeSincronizacion` incluía órdenes sin `client_order_id`
   (las de `POST /ordenes`) y al escribir su historial el insert fallaba, lo que cortaba toda la
   pasada. Además V16 le puso `client_order_id` a todas las órdenes que ya existían, así que ese campo
   no sirve para saber cuáles se mandaron a Alpaca. Ahora solo se reconcilian las que tienen evidencia
   de envío (algún intento registrado, id del broker o estado externo), cada una aislada; una orden
   local pendiente, migrada o nueva, conserva su estado y su historial.
4. **Consumidor que falla.** Con el multicaster por defecto, la excepción de un listener corta la
   entrega a los siguientes. `MulticasterEventosDominio` aísla a cada consumidor de los eventos de
   dominio y registra el error; los eventos del framework se comportan igual que antes.
5. **400 en vez de 403.** La validación del cuerpo corre antes que `@PreAuthorize`, así que un rol
   sin permiso ve los errores de validación. No deja hacer nada indebido, pero muestra las reglas
   del formulario. Se puede corregir moviendo las reglas por rol a `SecurityConfig`.
6. **Código HTTP distinto para lo mismo.** Conviene que crear una orden sin precio también responda
   502, o que ambos respondan 503. No se cambió para no romper al front sin acordarlo.

Además se revisó y está bien: JWT HS256 con secreto de al menos 32 bytes, emisor y expiración
validados; rotación de refresh tokens con revocación de la familia; MFA con bloqueo; hash ficticio
en el login para no delatar si el correo existe; actuator solo con `health` e `info`; Swagger
apagado en `prod`; CORS con lista explícita; webhooks de Stripe con firma.
