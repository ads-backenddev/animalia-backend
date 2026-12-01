# Tarea: panel web de gestión (protectoras y administradores)

Rama `feature/panel-web`, desde `develop` en `169e4ea`. Clasificación: **GRANDE**
(autenticación nueva y permisos).

## Alcance

Panel HTML renderizado en el servidor (Thymeleaf) dentro del mismo backend, en
`/gestion/**`, para dos perfiles:

- **Protectora ACTIVA**: sus animales (listado, alta, edición, foto, retirada),
  los interesados (matches de adopción) y el chat con consulta periódica.
- **Administrador**: protectoras pendientes (aprobar o rechazar), usuarios
  (buscar, bloquear, desbloquear) y reportes (listar y resolver).

Fuera de alcance: el resumen con estadísticas, la vista de valoraciones y
cualquier migración nueva.

## Decisiones (del usuario; no se cambian sin consultarle)

1. Thymeleaf en el servidor; vuelve la dependencia `spring-boot-starter-thymeleaf`.
2. El panel llama a los servicios existentes, nunca a la API por HTTP, y no
   duplica reglas de negocio ni de permisos.
3. Sesión con cookie y formulario de login, mismas credenciales que la app. Una
   segunda `SecurityFilterChain` solo para `/gestion/**`; la de la API no se toca.
4. Solo entran protectoras ACTIVAS y administradores; un ciudadano recibe un
   error de acceso aunque la contraseña sea correcta.
5. Chat con consulta periódica cada 5 s, sin WebSocket en el navegador.
6. Diseño sencillo de escritorio: fondo `#FBF1E5`, principal `#8B3A3A`, radio 16,
   la tipografía de la página de restablecer (la del sistema). Solo español.
   Sin CDN ni recursos externos.
7. Las fotos son rutas relativas `/fotos/<nombre>` y se usan tal cual.

## Resultado de la exploración (punto 0)

- **Endpoints que ya existen**: `/api/protectoras/panel/{animales,solicitudes,
  valoraciones,resumen}` (`ProtectoraPanelService`, que exige la protectora
  ACTIVA en cada llamada); `/api/adopcion` POST/PUT/DELETE
  (`AnimalAdopcionService`, con la propiedad del animal); `/api/admin/**`
  (`AdminService`: usuarios, protectoras, reportes y publicaciones).
- **Rutas**: nada usa `/gestion`. Se adopta la propuesta: `/gestion/**`, con
  `/gestion/login`.
- **Chat**: el envío ya existe por REST (`POST /api/chats/{id}/mensajes`) y por
  STOMP; los dos usan `MensajeService.enviar`, que comprueba el participante y
  difunde en `/topic/chat/{id}` tras el commit. El panel usa ese mismo método:
  no hace falta uno nuevo. Para la consulta periódica se añade a `ChatService`
  la lectura de los mensajes posteriores a uno dado, con la misma comprobación
  de participante.
- **Protectoras**: se registran por `POST /api/auth/registro/protectora` en
  PENDIENTE y las aprueba o rechaza `AdminService`; rechazar una ACTIVA retira
  sus animales disponibles, igual que bloquear su cuenta.
- **Fotos**: `FotoService.subir` (cupo diario, formato real, recodificación que
  quita el EXIF) y `exigirPropia` (la ruta relativa tiene que ser del usuario),
  que ya llama `AnimalAdopcionService` al publicar o cambiar la foto.
- **Huecos que el panel necesita y no rompen ninguna decisión**:
  - Buscar usuarios: hoy solo se filtra por rol y estado. Se añade un filtro de
    texto (nombre o email) a `UsuarioAdminSpec`, sin migración.
  - Leer un animal propio para el formulario de edición: se expone la
    comprobación de propiedad que ya tiene `AnimalAdopcionService`.
  - `GlobalExceptionHandler` es un `@RestControllerAdvice` global: las páginas
    del panel necesitan su propio manejador, que renderice HTML.
  - `CLAUDE.md` decía «Thymeleaf + Bootstrap 5»: Bootstrap queda fuera por la
    decisión 6 (sin recursos externos; el CSS es propio).

## Diseño

- **Cadenas**: `GestionSecurityConfig` con `@Order(1)` y `securityMatcher
  ("/gestion/**")`. La de la API no cambia: sin orden, va detrás y atiende el
  resto. La del panel no lleva `JwtAuthFilter`; la de la API es STATELESS y no
  lee la sesión.
- **Login**: `formLogin` con un `AuthenticationProvider` propio que llama a
  `AuthService.loginPanel` (las mismas comprobaciones que el login de la API,
  más el rol). Límite de intentos con `ControlIntentosService` y **las mismas
  claves** que la API (`ip:` y `cuenta:/api/auth/login:`), así que los intentos
  por la app y por el panel suman en el mismo contador.
- **Sesión**: cookie `RA_GESTION`, HttpOnly, SameSite=Lax, Secure en prod, ruta
  `/gestion` (no viaja a `/api`), solo por cookie (nada de `;jsessionid`).
  30 minutos de inactividad. Nuevo identificador al entrar. Logout por POST.
- **Vigencia**: un filtro comprueba en cada petición autenticada que la cuenta
  siga activa, con su rol y (si es protectora) ACTIVA, y que la contraseña no
  haya cambiado desde el login; si no, invalida la sesión.
- **Inactividad y consulta periódica**: la consulta del chat cada 5 s mantendría
  viva la sesión de Tomcat para siempre. El filtro guarda la última petición
  hecha por la persona y no cuenta las automáticas (cabecera
  `X-Peticion-Automatica`); pasados 30 minutos sin ninguna, expulsa.
- **Cabeceras**: CSP `default-src 'self'` con `frame-ancestors 'none'`,
  `form-action 'self'` y `base-uri 'none'`; `Referrer-Policy: no-referrer`;
  `nosniff`; `Cache-Control: no-store` (Spring Security lo pone en todas las
  respuestas de la cadena).
- **Confirmación** de las acciones: `confirm()` desde un JS propio en los
  formularios marcados con `data-confirmar` (sin JS en línea por la CSP).

## Subtareas

| # | Subtarea | Estado |
|---|----------|--------|
| 0 | Exploración y este documento | hecho |
| 1 | Seguridad del panel: cadena, login, sesión, CSRF, expulsión, cabeceras | hecho |
| 2 | Protectora: animales, interesados, chat con consulta periódica | hecho |
| 3 | Administrador: protectoras, usuarios, reportes | hecho |
| 5 | Pruebas transversales (cadenas, STOMP, cabeceras) | hecho |
| 6 | Prueba de humo en local con navegador automatizado | hecho |
| 7 | Documentación: README, CLAUDE.md, contrato, informe ENS | hecho |
| — | Revisión de la rama completa y correcciones | hecho |

## Verificado

- Punto 1:
  - `GestionSeguridadTest`, 17 pruebas: sin sesión al login (401 en la API JSON del panel), ciudadano y
    protectora pendiente o rechazada sin sesión, cada rol solo en lo suyo, CSRF en login, logout y POST,
    nuevo identificador de sesión al entrar, logout con auditoría y la cookie borrada, expulsión por
    bloqueo, rechazo, cambio de contraseña e inactividad (las consultas automáticas no cuentan), mensajes
    del login con lista cerrada y las cuatro cabeceras.
  - `LimiteIntentosGestionTest`, 5 pruebas: el contador por cuenta compartido con `/api/auth/login` en
    los dos sentidos, el reinicio tras un login correcto, el límite por IP y los 72 bytes.
  - `PerfilProdTest`: la cookie en prod es Secure, HttpOnly, Lax y solo `/gestion`, con 30 minutos.
  - 18 de 18 mutantes muertos.
  - Suite completa: 1095 pruebas, 0 fallos.
- Hallazgo de las pruebas: sin `Accept: text/html`, `formLogin` dejaba como punto de entrada el 401 de
  la API del panel. Se fija explícitamente: 401 en `/gestion/api/**` y el login en lo demás.
- Punto 2:
  - `GestionProtectoraTest`, 12 pruebas: el listado solo con lo suyo y la retirada con confirmación;
    alta con foto (ruta relativa propia y en el catálogo de la API); las validaciones del DTO en el
    alta y en la edición; una foto que no es imagen; edición conservando la foto; retirada con y sin
    CSRF; animal ajeno (ni formulario, ni guardar, ni retirar, y la foto subida se deshace); la foto y
    el animal en una sola transacción; interesados solo de la propia; chat (página, envío con y sin
    CSRF, el ciudadano lo tiene en su histórico, la consulta desde un id) y chat ajeno, todo en 403.
  - 11 de 11 mutantes muertos. El primero que sobrevivió (la transacción de la edición) se cubrió con
    la prueba directa al servicio.
  - Añadidos sin migración: `AnimalAdopcionService.dePropietaria`, `ChatService.mensajesPosteriores`
    (`MensajeRepository.buscarPosteriores`) y `GestionAnimalesService` (foto y animal en una
    transacción).
- Punto 3:
  - `GestionAdminTest`, 7 pruebas: aprobar y rechazar (con el motivo del DTO), las confirmaciones en
    la página, sin CSRF no cambia nada, una protectora no administra, la búsqueda por nombre o email sin
    distinguir mayúsculas y con los comodines de LIKE escapados, bloquear (motivo, autobloqueo, y la
    retirada de los animales de la protectora bloqueada) y desbloquear, y resolver un reporte.
  - 10 de 10 mutantes muertos.
  - Añadido sin migración: el filtro de texto de `UsuarioAdminSpec` y la sobrecarga de
    `AdminService.listarUsuarios`; la API no cambia.
- Punto 5 (las pruebas de cada punto van con él; aquí, las que cruzan las dos cadenas):
  - `GestionCadenasTest`, 4 pruebas contra el servidor real con HttpClient: la cookie sale HttpOnly,
    SameSite=Lax, ruta `/gestion` y sin Secure en local, y cambia al entrar; la API responde 401 con la
    cookie del panel; el panel manda al login (y su JSON, 401) con el token de la API; y un mensaje
    enviado desde el panel llega por STOMP a `/topic/chat/{id}` a un ciudadano suscrito.
  - 5 de 5 mutantes muertos: el filtro JWT en la cadena del panel, la API con sesión, la difusión STOMP
    quitada y la cookie sin HttpOnly o con SameSite=None.
- Punto 6, prueba de humo con Edge sin ventana (DevTools), contra el jar de la rama en el 8091 y la
  base local de desarrollo, sin imprimir emails, contraseñas, tokens ni cookies: TODO BIEN.
  - Una protectora se registra por la API (y la API aún no la deja entrar); el administrador la aprueba
    en el panel, con la confirmación de `gestion.js`.
  - La protectora da de alta un animal con foto (multipart con CSRF): sale en el listado con la ruta
    relativa `/fotos/<nombre>`, la imagen carga, y está en el catálogo de `GET /api/adopcion`.
  - Un ciudadano hace match por la API; la protectora lo ve en Interesados, abre el chat y le escribe;
    el mensaje está en el historial del ciudadano (`GET /api/chats/{id}/mensajes`), y la respuesta del
    ciudadano por la API aparece sola en el panel en menos de 5 s.
  - Sin errores de JavaScript ni de la CSP en la consola, y el log de la aplicación sin ningún email,
    contraseña, token ni cookie; la auditoría registra `LOGIN_PANEL` y `LOGOUT_PANEL`.
  - Todo lo creado se borró (filas y el archivo de la foto).
  - Lo que encontró: el navegador pedía `/favicon.ico`, que es de la API y responde 401. El panel tiene
    ahora su icono (`icono.svg`), con su comprobación en `GestionSeguridadTest` (mutante muerto).
- Punto 7: README (stack y estado), CLAUDE.md (el panel construido y sus reglas), contrato (nota en la
  cabecera, §23 remite a §24, y §24 nuevo con rutas, seguridad, chat, fotos y recursos) e
  `informe-ens.md` (§8 nuevo sobre sesión, cookies, CSRF, cabeceras y las dos cadenas, y los ajustes de
  §0, §2.1 y §7). `memoria-bd.md` no cambia: no hay ninguna migración.

- Revisión de la rama completa (agente general con las instrucciones del code-reviewer, que no carga
  en esta sesión), 10 hallazgos, ninguno de seguridad grave. Corregidos:
  1. `chat.js`: el mensaje propio movía el punto de la consulta y se podía saltar uno del otro que
     llegara justo antes. Ahora solo lo mueve la consulta, y los mensajes se insertan por id. Comprobado
     en la prueba de humo con el caso del cruce, que falla con el código anterior.
  2. Los errores fuera de un controller del panel (ruta inexistente, GET a una acción POST, subida
     demasiado grande) salían como un 401 vacío de la cadena de la API, porque el reenvío a `/error` no
     empieza por `/gestion`. La cadena del panel atiende ahora ese reenvío (`esDelPanel`) y
     `GestionErrorViewResolver` pinta la página de error del panel (404, 405, 413...).
  3. Una foto de más de 5 MB acababa en ese mismo 401; ahora es un 413 con una página que lo dice.
  4. Dos Javadoc desplazados por los métodos nuevos, recolocados.
  7. El filtro de vigencia se salta `/gestion/recursos/**`: ni consulta a la base de datos ni cuenta
     como actividad.
  8. El texto de búsqueda de usuarios, como mucho 150 caracteres (400 si pasa).
  9. El orden de los mensajes iniciales del chat pasa a `ChatService.ultimosMensajes`.
  - Pruebas nuevas: `GestionCadenasTest` (errores y foto grande, contra el servidor real),
    `GestionProtectoraTest.chatEnOrden`, y comprobaciones nuevas en `GestionSeguridadTest` y
    `GestionAdminTest`. 6 de 6 mutantes muertos, más el de `chat.js` en la prueba de humo.

- Después de la revisión, a petición del usuario: la ruta provisional en `fotoUrl` desaparece.
  `GestionAnimalesService` sube primero la foto, pone su ruta real en el DTO y lo valida después
  (`AnimalNoValidoException`); si la validación falla, la transacción se deshace y la foto se borra
  (fila, archivo y cupo). Pruebas: campos no válidos con foto válida, en el alta y en la edición, y
  con una foto que no es imagen, el error es el de la foto. 4 de 4 mutantes muertos, entre ellos el
  controller con la ruta provisional de antes.

## Decisiones a revisar

- La confirmación de las acciones es un `confirm()` de `gestion.js`, sin página intermedia.
- La sesión caduca por inactividad de la persona, no de la pestaña: las consultas del chat no cuentan.

## Riesgos residuales (sin corregir, aceptados)

- Cada visita anónima a la página de login crea una sesión para guardar el token CSRF, y dura 30
  minutos; muchas visitas sin cookie ocupan memoria. El límite de intentos solo cuenta los POST.
- Un POST anónimo multipart a una ruta del panel hace que Tomcat lea hasta 10 MB antes de que el
  CSRF lo rechace.
- Una sesión abierta justo en el segundo anterior a un cambio de contraseña sigue valiendo: es la
  tolerancia de un segundo de los JWT, que el panel hereda (`UsuarioPrincipal`).
- Las sesiones viven en memoria: un reinicio o un despliegue las cierra todas.

## Pendiente

- Nada del encargo. Merge `--no-ff` en develop (`71459b3`) y push el 29-11-2026, tras la prueba
  manual del usuario. Lo que queda del backend está en `docs/tareas/pendientes-backend.md`.
