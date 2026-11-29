# Backend — Plataforma de rescate animal (Proyecto Intermodular DAM)

## Contexto
API REST para una plataforma de rescate y localización animal en
España. Gestiona alertas de mascotas perdidas con geolocalización en
tiempo real, sistema de match tipo swipe, chat, y catálogo de adopción
con protectoras verificadas.

## Stack
- Java 17 + Spring Boot 4.0.7 (Maven)
- PostgreSQL + PostGIS (Hibernate Spatial para tipos Point)
- Flyway para versionar el esquema (ddl-auto=validate, no update)
- Spring Security + JWT (stateless, sin sesiones) para la API REST
- WebSockets con STOMP (mapa en tiempo real, chat, notificaciones)
- Thymeleaf (panel web de gestión de protectoras y administradores):
  construido, en /gestion/** y aparte de la API (docs/api-rest.md §24).
  Renderizado en el servidor; CSS y JS propios, sin Bootstrap ni ningún
  recurso externo (la CSP del panel solo admite 'self'). Tiene su propia
  SecurityFilterChain (GestionSecurityConfig) con sesión, cookie y CSRF; la
  cadena de la API no se toca para el panel.

## Panel web — reglas
- El panel llama a los services existentes, nunca a la API por HTTP, y no
  duplica reglas de negocio ni de permisos: la propiedad de un recurso la
  comprueba el service, igual que para la API.
- Controllers de páginas en controller/gestion/ (errores como HTML con
  GestionPaginasAdvice); el JSON del panel (GestionChatApiController) va
  fuera de ese paquete y sus errores son los de la API.
- Ni scripts ni estilos en línea en las plantillas: todo en
  static/gestion/recursos/. Toda acción que modifica algo va por POST con
  CSRF; las destructivas, con data-confirmar.
- Docker + Docker Compose para desarrollo local

## Arquitectura — por capas, estricta
controller/  -> capa de aplicación (REST, valida entrada, delega a service)
service/     -> capa de negocio (TODA la lógica vive aquí)
repository/  -> capa de datos (interfaces Spring Data JPA, sin lógica)
model/       -> entidades JPA

Regla dura: un controller NUNCA llama a un repository directamente.
Un repository NUNCA contiene lógica de negocio.

## Convenciones de código
- Lombok para getters/setters (@Data o @Getter/@Setter), nunca manual.
- DTOs de entrada en dto/request/, de salida en dto/response/. Los
  controllers NUNCA devuelven entidades JPA directamente.
- Toda excepción de negocio extiende de una RuntimeException gestionada
  en exception/GlobalExceptionHandler.
- Los endpoints protegidos por rol usan @PreAuthorize, nunca
  comprobación manual del rol dentro del método.
- Los campos de geolocalización usan org.locationtech.jts.geom.Point
  (Hibernate Spatial), nunca latitud/longitud como campos separados.

## Base de datos — el esquema lo manda Flyway
El esquema vive en migraciones (src/main/resources/db/migration), no lo
genera Hibernate: ddl-auto está en `validate`.

Regla dura: cualquier cambio en una entidad JPA —campo nuevo, cambio de
tipo, índice, unicidad, valor nuevo en un enum con CHECK— necesita su
migración `V<n>__<descripcion>.sql` en el mismo commit. Sin ella la
aplicación no arranca: `validate` compara entidades contra tablas y
falla. Es a propósito; antes `update` ignoraba en silencio los cambios
de tipo, de CHECK y de unicidad, y el código y la base de datos acababan
describiendo cosas distintas.

- Nunca editar una migración ya aplicada: Flyway guarda su checksum y el
  arranque falla. Todo cambio va en una migración nueva.
- `validate` NO comprueba índices ni unicidad, solo columnas, tipos y
  nulabilidad. Un @Index que solo esté en la anotación de la entidad no
  existe en la base de datos: hay que crearlo también en la migración.

## Git y commits
- GitFlow: main / develop / feature/<nombre> / release/ / hotfix/
- Conventional Commits: feat:, fix:, docs:, refactor:, test:
- Nunca commitear directamente a main o develop sin pasar por una rama
  feature/.

## Referencia de diseño
- docs/api-rest.md — contrato completo de endpoints (lo generarás en
  la Tarea 4)
- Este mismo CLAUDE.md contiene el resumen de requisitos y el modelo
  de datos completo — considéralo la fuente de verdad.

## Lo que NO debes hacer sin permiso explícito
- No renombrar entidades, campos o endpoints ya definidos aquí sin
  confirmarlo conmigo primero.
- No añadir dependencias nuevas al pom.xml sin justificarlo.
- No hacer push a un repositorio remoto.
- No implementar lógica de negocio real en esta primera fase de
  scaffolding (ver Tarea 2) — solo estructura.
