# Pendientes del backend

Estado a 01-12-2026, sobre develop después del merge del panel web (`71459b3`). Recoge lo que queda
por hacer o por decidir y que no está escrito en otro sitio, más un índice de lo que ya está anotado
en el contrato y en las tareas.

---

## 1. Correcciones del contrato (`docs/api-rest.md`)

### 1.1 §13: el token del WebSocket va en la cabecera del handshake

- **Qué hay ahora.** `JwtHandshakeInterceptor` acepta el JWT de dos formas: la cabecera
  `Authorization: Bearer` o el parámetro `?token=`. La §13 presenta el parámetro como la forma de
  conectarse (`ws://<host>/ws?token=<jwt>`) y la cabecera solo como alternativa.
- **Qué hay que hacer.**
  - Documentar la cabecera `Authorization: Bearer <jwt>` en el handshake como la forma normal. La
    app Android puede ponerla, porque OkHttp no tiene la limitación de la API WebSocket de los
    navegadores.
  - Dejar `?token=` como excepción, explicando su riesgo: la URL con el token puede acabar en los
    logs del proxy o de la plataforma (el mismo motivo por el que la §23 vigila la query string
    del enlace de recuperación).
- **Valorar** dejar de aceptar `?token=`.
  - **A favor:** ningún cliente actual lo necesita. El panel web no usa WebSocket (consulta cada
    5 s por `/gestion/api`) y la app puede mandar la cabecera.
  - **En contra:** cerraría la puerta a un cliente de navegador que use STOMP.
  - **Si se quita:**
    - cambiar `JwtHandshakeInterceptor.extraerToken`;
    - adaptar las pruebas que conectan con `?token=` (`JwtHandshakeInterceptorTest` y las de
      STOMP de extremo a extremo);
    - reescribir la §13.

### 1.2 §13: qué pasa de verdad cuando se rechaza un SUBSCRIBE

- **Qué dice ahora.** La §13 dice que los errores de la revalidación (`Tu sesión ha caducado`,
  `Tu sesión ya no es válida`, `Tu cuenta ha sido bloqueada por un administrador`) «llegan por
  `/user/queue/errores`».
- **Qué pasa de verdad.**
  - `ChatSuscripcionInterceptor` lanza `MessagingException` en el canal de entrada. Eso hace que
    Spring responda con una **trama `ERROR` de STOMP y cierre la conexión**.
  - Afecta a los rechazos del SUBSCRIBE (sesión no válida, chat ajeno o inexistente, comodín,
    destino mal formado) y también a la revalidación en un SEND.
  - `/user/queue/errores` solo recibe los errores que lanza el `@MessageMapping` del envío
    (validación, chat ajeno o inexistente en el envío, 500). Esos no cierran la conexión.
- **Qué hay que hacer.**
  - Corregir el párrafo de la revalidación en la §13 y la tabla de destinos.
  - Explicar a la app que, tras un rechazo, tiene que reconectar con un token válido. Si la sesión
    ya no vale, tiene que ir al login.

## 2. API: `GET /api/chats` con el contexto de cada conversación

- **El problema.** `ChatResumenResponse` lleva `id`, `otroParticipante`, `ultimoMensaje`,
  `noLeidos` y `createdAt`. El nombre de la protectora y el del animal (o la especie de la alerta)
  solo están en `GET /api/chats/{id}` (`ChatDetalleResponse`). La app tiene que hacer un GET por
  conversación para pintar la lista: es un N+1 desde el cliente.
- **Qué hay que hacer.**
  - Añadir al resumen los campos de contexto que la lista necesita, como mínimo `tipoPublicacion`,
    `protectoraNombre` y `animalNombre` (y para los avistamientos, `alertaEspecie`). Se aplica el
    mismo recorte que en el detalle cuando la publicación está retirada.
  - Resolverlo en `ChatService.listarMisChats` en lote (una consulta por tipo de publicación para
    toda la página), no por chat.
  - Actualizar la §7 y avisar a la sesión de Android.

## 3. Limitación conocida: el envío de mensajes no es idempotente

- **El problema.** Ni `POST /api/chats/{id}/mensajes` ni `/app/chat/{chatId}/enviar` (ni
  `POST /gestion/api/chats/{id}/mensajes`) aceptan una clave de idempotencia. Si el cliente
  reintenta un envío cuya respuesta se perdió (un corte de red, un timeout), el mensaje se guarda
  dos veces y el otro participante lo ve duplicado.
- **Posible solución.**
  - Un `idCliente` (UUID generado por la app) en `EnviarMensajeRequest`.
  - Una columna con `UNIQUE (chat_id, emisor_id, id_cliente)`, que requiere migración nueva y
    consultarlo antes.
  - Ante el choque, devolver el mensaje ya guardado en vez de crear otro.
- **Mientras tanto,** documentarlo en la §7 como limitación aceptada.

## 4. Futuro

### 4.1 Notificaciones push con FCM

- **Hoy.** Las notificaciones se guardan y se leen con `GET /api/notificaciones` (§12), y
  `/user/queue/notificaciones` (§13) está declarado pero nadie emite por él.
- **Qué haría falta:**
  - **Tabla de dispositivos** (migración nueva, a consultar): token FCM, usuario, plataforma y
    fechas de alta y de último uso, con `UNIQUE` en el token. Además, la baja de la cuenta (RF-19),
    el logout y el bloqueo tienen que borrar o desactivar sus tokens.
  - **Endpoints:** registrar un token del dispositivo propio y darlo de baja (por ejemplo
    `PUT /api/usuarios/me/dispositivos/{token}` y `DELETE` sobre la misma ruta).
  - **Envío:**
    - desde `NotificacionService.trasConfirmar`, después del commit, como hoy la escritura del aviso;
    - en el ejecutor `@Async` y con esperas acotadas, igual que el correo;
    - borrando los tokens que FCM dé por no válidos;
    - sin datos personales en la carga más allá de lo que la notificación muestra.
  - **Credencial de servicio de Firebase:** como variable de entorno de producción, nunca en el
    repositorio.
  - **Pool de conexiones:** contar los hilos del envío en `ComprobacionPoolConexiones`, si escriben
    en la base de datos (ver el aviso de `trasConfirmar`).

### 4.2 Auditoría con la skill de Cloudflare

Pasar la auditoría de seguridad con la skill de Cloudflare cuando esté el despliegue y contrastar
el resultado con el informe ENS (`informe-ens.md`, fuera del repositorio).

### 4.3 Despliegue según la §23

- Seguir la *Lista para el despliegue* de la §23.
- Hacer las cuatro comprobaciones que quedan para Railway: C1 (IP del cliente detrás del proxy),
  D4 (TLS hasta PostgreSQL), la página del enlace de recuperación con el dominio real y la versión
  de Java con `-XX:-UseBASE64Intrinsics` en el contenedor.
- La release **v1.0.0** espera a ese despliegue: **no se toca `main` ni se crea ninguna tag** hasta
  entonces.

## 5. Lo que solo estaba en la conversación

- **Contraseña del administrador de prueba en la base local.** Para probar el panel se le puso una
  contraseña aleatoria nueva; se comunicó por el chat y no está escrita en ningún sitio. Hay que
  cambiarla desde el enlace de recuperación (Mailpit, `http://localhost:8025`) o volver a fijarla
  cuando haga falta. Es solo la base de desarrollo.
- **Ramas locales antiguas.** `feature/panel-admin` y `feature/panel-protectora` siguen en local,
  anteriores al panel web y sin tocar. Hay que decidir si se borran.
- **Informe ENS fuera del repositorio.** `informe-ens.md` (en Descargas) recibió la §8 del panel web
  y ajustes en §0, §2.1 y §7. No está versionado, así que hay que guardar copia donde corresponda.
- **Memoria del equipo de desarrollo.** Con unos 15,8 GB y muy poca memoria libre, Claude Code para
  los procesos en segundo plano: el backend del 8081 se paró dos veces aunque tenía la heap
  limitada a 512 MB. Para pruebas manuales largas, arrancarlo desde una terminal propia:
  `java -Xmx512m -jar target/backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local --server.port=8081`.
- **Cómo contar las pruebas.** El atributo `tests` de los informes de Surefire no cuenta los
  `@Nested`: suma 1109. Contando los `<testcase>`, que es lo que da Maven, son 1124 (develop
  `71459b3`).
- **Decisiones del panel a revisar** (`docs/tareas/panel-web.md`):
  - la confirmación con `confirm()` sin página intermedia;
  - la inactividad contada por la persona y no por la pestaña.

## 6. Ya anotado en otros sitios (índice)

| Pendiente | Dónde |
|---|---|
| Cerrar las conexiones WebSocket abiertas al bloquear o dar de baja una cuenta: hoy siguen recibiendo hasta desconectarse | Contrato §17, `ChatSuscripcionInterceptor` |
| Emitir por `/user/queue/notificaciones` | Contrato §13 |
| Tabla de salida para no perder avisos si el proceso cae tras el commit | Contrato §12 |
| Rehashear a coste 12 las contraseñas antiguas de coste 10 en un login correcto | Contrato y `SecurityConfig` |
| Cupo diario por día de Madrid, que no es correcto para Canarias | Contrato §16 y `MatchService` |
| Riesgos residuales del panel: sesiones anónimas del login, lectura de 10 MB antes del CSRF, tolerancia de un segundo y sesiones en memoria | `docs/tareas/panel-web.md` |
| Pendientes y fuera de alcance de cada bloque | Contrato §16 a §23, apartados *Fuera de alcance, pendientes* |
