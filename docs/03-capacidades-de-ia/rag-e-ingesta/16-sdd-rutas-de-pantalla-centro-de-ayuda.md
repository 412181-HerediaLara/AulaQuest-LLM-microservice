# SDD — Ruta de la pantalla de cada guía del Centro de ayuda (campo `route`)

> **Estado:** IMPLEMENTADO en `feature/rag-centro-ayuda` (PR #488). **Fecha:** 2026-11-11 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`12-sdd-rag-manuales-ayuda.md`](12-sdd-rag-manuales-ayuda.md) y el SDD de lectura
> estructurada (endpoints `/help/features`).
> **Rama:** `feature/rag-centro-ayuda` → PR contra `develop` (`AGENTS.md` §6.A).
> **Consumidor:** frontend, `SPEC-help-center-manual-sections.md` del front (botón «Abrir la pantalla»).
> **Aprobado:** la migración `V221` (§4) y el cambio de contrato OpenAPI (§5).
> **Base leída:** `origin/develop` `78d38999d` y el worktree `feature-rag-centro-ayuda` (con los
> endpoints `/help/features` implementados y sin commitear).

## 1. Problema

El manual solo dice dónde está una pantalla con palabras (`Menú lateral › «Monitoreo» › pestaña
«Alertas»`). Para el botón «Abrir la pantalla» el front necesita una ruta (`/admin/alerts`). Hoy la
resuelve con una tabla propia por número de guía, que no reacciona cuando el manual cambia.

## 2. Decisión

El backend guarda y devuelve la ruta. La carga una persona con permiso de gestión de manuales, no se
deduce del PDF. El detalle de la guía suma un campo `route` (puede ser `null`).

Fuera de alcance: cambiar el parser o el texto de los manuales, el chat, el RAG, deducir rutas
automáticamente, rutas por organización (los manuales hoy se cargan solo con alcance `PLATFORM`).

## 3. Hallazgos que condicionan el diseño (verificados en el código)

1. **Una columna en `help_manual_chunks` no sirve.** `HelpManualIngestionService.activate` llama a
   `deleteSuperseded(audience, org, manualId)` dentro de la transacción de activación y
   `help_manual_chunks.manual_id` tiene `ON DELETE CASCADE` (V220). Cada manual nuevo borra los
   fragmentos del anterior y la ruta se perdería.
2. **El número de guía no es estable.** `featureNumber` identifica una guía solo dentro de un manual
   (`HelpSectionRef`). Un capítulo reordenado cambia los números y una ruta guardada por número
   quedaría apuntando a otra pantalla sin avisar.
3. **El título sí sobrevive a un reordenamiento.** Está en `help_manual_chunks.feature_title` de cada
   fragmento y lo devuelve el detalle.
4. **La carga y la gestión son de plataforma.** Los endpoints de manuales usan `llm.help-manual.read`
   y `llm.help-manual.write` (`PLATFORM_SUPER_ADMIN`). La lectura de guías no usa
   `@RequirePermission`: la audiencia sale de `HelpAudienceResolver`.
5. **El detalle ya existe** (`HelpFeatureQueryService.detail`, `HelpFeatureDetailResponse`) y es el
   punto donde se agrega el campo. Recibe `audience` y `organizationId`.

## 4. Persistencia (requiere aprobación: migración Flyway)

Tabla aparte, sin clave foránea a `help_manuals`, para que sobreviva a las recargas de manual.
Siguiente migración libre después de `V220__help_manuals_and_chat.sql`: confirmar el número al crear
la rama (`ls app/src/main/resources/db/migration | sort -V | tail`).

```sql
-- V221: ruta de la pantalla que describe cada guía del Centro de ayuda.
-- Sin FK a help_manuals: un manual nuevo reemplaza al anterior y borra sus fragmentos.
CREATE TABLE llm.help_feature_routes (
  id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  audience      VARCHAR(24)  NOT NULL,            -- STUDENT | PROFESSOR | GESTOR | ADMIN
  title_key     VARCHAR(300) NOT NULL,            -- título normalizado de la guía (§4.1)
  feature_title VARCHAR(300) NOT NULL,            -- título tal como se cargó, para mostrarlo
  feature_number VARCHAR(16) NOT NULL,            -- número al cargar; solo informativo
  route         VARCHAR(200) NOT NULL CHECK (route ~ '^/[A-Za-z0-9._~/-]*$' AND route NOT LIKE '%//%'),
  updated_by    UUID         NOT NULL,
  updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT help_feature_routes_uk UNIQUE (audience, title_key)
);
```

Alcance de plataforma únicamente: no hay `organization_id` porque los manuales se cargan solo con
`HelpScope.PLATFORM` (SDD 12, D13). Si algún día hay manuales por organización, se agrega la columna
con su propio SDD.

### 4.1 Clave de la guía

`title_key` es el título sin tildes, en minúsculas, con espacios colapsados y sin signos de
puntuación (misma normalización que `HelpBlockType.fromHeading`: `Normalizer` NFD + `\p{M}` + `lowerCase(Locale.ROOT)`).
Sobrevive a un reordenamiento; si el manual edita el título, la ruta deja de resolverse (el botón se
oculta, nunca apunta a otra pantalla) y aparece como «sin ruta» en la pantalla de gestión (§6.3).

## 5. Contrato (aditivo sobre v1; requiere aprobación)

Base `${app.api.private-path}/v1/help`. JSON en `snake_case`.

### 5.1 Lectura (la usa el Centro de ayuda)

`GET /help/features/{featureNumber}` suma un campo al detalle:

```jsonc
{ "number": "12.3", "title": "…", "route": "/admin/alerts", /* … resto sin cambios … */ }
```

`route` es `null` cuando la guía no tiene ruta cargada. Se serializa siempre (`JsonInclude.ALWAYS`,
como `label` en los ítems). Compatible hacia atrás: es un campo nuevo.

### 5.2 Gestión (la usa la consola de manuales)

| Método y ruta | Permiso | Cuerpo / respuesta |
|---|---|---|
| `GET /help/routes?audience=ADMIN` | `llm.help-manual.read` | `200` lista de guías del manual activo con su ruta |
| `PUT /help/routes/{audience}` | `llm.help-manual.write` | cuerpo: lista completa; `200` con el resultado |
| `DELETE /help/routes/{audience}/{featureNumber}` | `llm.help-manual.write` | `204` |

```jsonc
// GET /help/routes?audience=ADMIN  → una fila por guía del manual ACTIVO de esa audiencia
{ "audience": "ADMIN", "manual_version": 3, "items": [
  { "feature_number": "12.3", "feature_title": "Revisar las alertas activas…", "route": "/admin/alerts" },
  { "feature_number": "12.4", "feature_title": "Enviar una alerta manual…", "route": null } ],
  "orphans": [ { "feature_title": "Una guía que ya no existe", "route": "/admin/viejo" } ] }

// PUT /help/routes/ADMIN  → reemplaza las rutas de esa audiencia
{ "items": [ { "feature_number": "12.3", "route": "/admin/alerts" } ] }
```

Reglas:

- `audience` se valida con `HelpAudience.fromName`; desconocida → `400` (`HelpInvalidParameterException`).
- `PUT` resuelve cada `feature_number` contra el manual **activo** de la audiencia y guarda el
  **título** de esa guía como `title_key`. Si no hay manual activo → `404`; si un número no existe →
  `422` con la lista de números inválidos y no se guarda nada (todo o nada, una transacción).
- Una entrada sin `route` (o `null`) borra la ruta de esa guía. Las guías que no aparecen en el
  cuerpo **no** se tocan: `PUT` es un upsert por lote, no un reemplazo destructivo.
- `route`: debe empezar con `/`, solo `[A-Za-z0-9._~/-]`, sin `//`, máx. 200. Se rechaza todo lo que
  parezca otra cosa (`http://…`, `//host`, `javascript:`, `..`) con `422`. Es una ruta de la app, no
  una URL.
- `orphans`: rutas guardadas cuyo título ya no está en el manual activo. Se informan para que la
  persona las reasigne o las borre; no se devuelven al Centro de ayuda.
- Errores en `ProblemDetail` (`ApiExceptionHandler`): `401`, `403`, `404`, `422`. Sin stacktrace.

## 6. Diseño

Hexagonal, paquete `help` en cada capa. DTOs como `record`, inyección por constructor, handlers no
`final`, `domain` sin Spring.

### 6.1 Capas

- **`domain/help/HelpAppRoute`**: record con el valor validado (el patrón del §5.2) y
  `HelpInvalidRouteException` (nueva, `domain`). Una sola fuente de la regla; el `CHECK` de SQL es la
  segunda barrera.
- **`domain/help/HelpTitleKey`**: función pura `of(title)` (§4.1), con tests de tabla.
- **`application/port/out/help/HelpFeatureRoutePort`**: `findByTitleKey(audience, titleKey)`,
  `findAll(audience)`, `upsertAll(audience, entries, userId)`, `delete(audience, titleKey)`.
- **`adapter/out/persistence/help/JdbcHelpFeatureRouteRepository`**: `JdbcTemplate` con SQL
  explícito, como `JdbcHelpManualChunkRepository`. `upsertAll` con `INSERT … ON CONFLICT
  (audience, title_key) DO UPDATE`.
- **`application/service/help/HelpFeatureRouteService`**: arma el listado (guías del manual activo
  con `listFeatures` + rutas guardadas + huérfanas), valida el lote contra el manual activo y escribe
  en una transacción.
- **`HelpFeatureQueryService.detail`** (existente): suma `route =
  routes.findByTitleKey(audience, HelpTitleKey.of(featureTitle))` y lo agrega a `HelpFeatureDetail`.
  Una consulta por detalle, sobre el índice único.
- **`adapter/in/web/help/HelpFeatureRouteController`**: `GET`, `PUT`, `DELETE`. `@RequirePermission`
  con `legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE}`, igual que `HelpManualController`, y
  `GatewayUserSupport.requireHumanAccount()`.
- **`HelpFeatureDetailResponse`**: campo `route`.

### 6.2 Por qué no a la ingesta

No se toca `HelpManualIngestionService`, el parser ni los embeddings. Un manual nuevo conserva las
rutas cuyo título no cambió; las demás quedan como «sin ruta» y como huérfanas. No hay reindexado.

### 6.3 Qué ve la persona que gestiona

La consola de manuales (front, PR #2359) puede listar `GET /help/routes`, mostrar las guías sin
ruta y los huérfanos tras cada carga, y guardar con `PUT`. Ese cambio de front va en su propio PR.

## 7. Seguridad

- Escribir rutas es de plataforma (`llm.help-manual.write`); el Centro de ayuda solo las lee, sin
  permiso nuevo. Ninguna audiencia de usuario final puede cambiar a dónde lleva un botón.
- La ruta nunca se interpreta en el servidor ni se redirige desde él: es un dato que el front valida
  contra su router antes de usarlo como `routerLink`. Aun así el patrón estricto evita guardar
  esquemas, hosts o `..`.
- La audiencia sale de la sesión; el alcance es de plataforma. Un alumno no ve rutas de otro manual.
- `updated_by` registra quién cambió la ruta (`HumanPrincipalSupport.requireUser().delegatedUserId()`).
- Aplica el hallazgo de `13-sdd-vista-previa-manuales-ayuda.md` §9: con `AUTHZ_MODE=on` una cuenta de
  plataforma sin organización es denegada en `/help/**` de gestión. Hoy el flujo funciona en modo
  `off`; no se resuelve en este servicio.
- Sin secretos ni datos personales en el log; `LOG.debug` con el título y la audiencia al descartar
  una ruta huérfana.

## 8. Pruebas (cobertura ≥ 90 %)

- `HelpTitleKeyTest`: tildes, mayúsculas, espacios, puntuación, título vacío.
- `HelpAppRouteTest`: válidas (`/admin/alerts`); rechazadas (`http://x`, `//x`, `javascript:x`,
  `/a/../b`, `/a b`, vacía, > 200).
- `HelpFeatureRouteServiceTest`: listado con guías con y sin ruta; huérfanas; lote todo o nada
  (un número inválido no guarda nada); upsert; una entrada sin ruta borra; sin manual activo → 404.
- `HelpFeatureQueryServiceTest`: el detalle trae `route`; `null` sin ruta; **tras un reordenamiento
  de números la ruta sigue a la guía por su título**; título editado → `null`.
- `HelpFeatureRouteControllerTest`: `200`/`204`; `400` audiencia; `404`; `422` con lista de números;
  `403` sin permiso y con cuenta de servicio.
- `JdbcHelpFeatureRouteRepositoryTest` (Testcontainers): upsert, unicidad `(audience, title_key)`,
  el `CHECK` rechaza `http://`, la tabla sobrevive a `deleteSuperseded`.
- `HelpFeatureRouteIT` (filtro de seguridad real): una carga de manual nueva conserva las rutas de
  los títulos que siguen; los permisos de lectura y escritura.
- Actualizar: `AllEndpointsRequireIdentityIT` (+3 rutas), `develop-route-roles.tsv` (las tres **sí**
  llevan `@RequirePermission`, a diferencia de `/help/features`) y `PersonRoutePermissionsTest` si
  corresponde.

## 9. Plan

1. **Aprobaciones**: migración (§4) y contrato (§5). Sin ellas no se escribe SQL ni se toca OpenAPI.
2. `HelpTitleKey`, `HelpAppRoute` y sus tests (sin Spring).
3. Migración `V221`, puerto, repositorio JDBC y su test de integración.
4. Servicio de rutas y cambio en `HelpFeatureQueryService.detail`.
5. Controller, respuestas, excepción y mapeo en `ApiExceptionHandler`.
6. `docs/contracts/llm-service.openapi.yaml`: `route` en el detalle y las tres operaciones nuevas;
   matriz de rutas e inventario de identidad.
7. Gate de `AGENTS.md` §6.D: `git diff --check`, `./mvnw clean compile`, `./mvnw verify`,
   `./mvnw jacoco:report`, y la prueba focalizada de las clases tocadas.
8. Commit local Conventional Commits, sin `Co-Authored-By` y sin `git push`.

**Dependencia:** los endpoints `/help/features` están en el worktree sin commitear. Este cambio se
apoya en `HelpFeatureQueryService` y `HelpFeatureDetailResponse`: conviene que ese trabajo entre
primero a `develop`, o que esta rama parta de él.

## 10. Cambios en el frontend (otro PR)

- `HelpFeatureDetail` suma `route: string | null`. `HelpArticleComponent` usa `detail.route` y ya no
  `help-screen-routes.ts`, que pasa a ser respaldo o se elimina.
- Antes de armar el `routerLink`, el front comprueba que la ruta exista en su router; si no, oculta
  el botón. El backend no conoce las rutas del front.
- La consola de manuales gana la edición de rutas (§6.3).

## 11. Riesgos

| Riesgo | Mitigación |
|---|---|
| El manual edita un título y la ruta se pierde | Aparece como «sin ruta» y como huérfana; el botón se oculta, no apunta mal |
| Dos guías con el mismo título en un manual | `UNIQUE (audience, title_key)` lo impediría: el `PUT` falla con `422` y nombra el título repetido |
| Alguien carga una ruta que el front no tiene | El front valida contra su router; sin coincidencia, no hay botón |
| Una ruta con esquema o host | Patrón estricto en dominio, servicio y `CHECK` de SQL |
| El Gateway no enruta `/help/routes` | Bloquea la prueba de punta a punta, no el desarrollo |

## 12. Preguntas abiertas

| # | Pregunta | Si nadie responde |
|---|---|---|
| R1 | ¿Se aprueba la migración `V221` (tabla `help_feature_routes`)? | No se implementa; el front sigue con su tabla |
| R2 | ¿Se aprueba el cambio de contrato (campo `route` y tres operaciones)? | Ídem |
| R3 | ¿Clave por título normalizado o por número + título? | Por título: sobrevive a reordenamientos |
| R4 | ¿Quién carga las rutas de cada manual? | La persona que sube el manual, desde la consola de manuales |
| R5 | ¿Hay que cargar un archivo de rutas junto con el PDF? | No en v1; `PUT` aparte |
| R6 | ¿Rutas por organización en el futuro? | Fuera de alcance; se agrega columna con otro SDD |

## 13. Mensaje para el equipo de Frontend

> El detalle `GET /api/llm/v1/help/features/{number}` suma `route` (string o `null`): la ruta de la
> app, relativa a la organización (`/admin/alerts`). Viene de una tabla que mantiene la plataforma y
> sobrevive a las recargas del manual; si el título de la guía cambia, vuelve a `null`. Validen la
> ruta contra su router antes de usarla. Para gestionarlas: `GET /help/routes?audience=`,
> `PUT /help/routes/{audience}` y `DELETE /help/routes/{audience}/{featureNumber}`, con
> `llm.help-manual.read` / `llm.help-manual.write`.

## 14. Estado y decisiones posteriores

- **Código de error:** el `422` usa `LLM_HELP_ROUTE_INVALID` (agregado al catálogo y al OpenAPI).
- **Pruebas:** `HelpFeatureRouteIT` cubre, contra Postgres real, la persistencia, la recarga de manual
  (la ruta sigue al título y no al número), huérfanas, `422` sin guardar nada, permisos y los `CHECK`/
  `UNIQUE` de SQL.
- **Portada del PDF:** `POST /help/manuals` rechaza (400) un manual cuya portada no coincide con la
  audiencia elegida (ver SDD 12, §7).
- **No se implementó** `POST /help/manuals/{id}/versions` (impedir cambiar la audiencia al actualizar):
  se decidió resolverlo en el front y con la validación de portada.
- **Pendiente:** las rutas huérfanas no se pueden borrar (el `DELETE` resuelve por número en el manual
  activo). Propuesta: `DELETE /help/routes/{audience}?feature_title=…`, que requiere aprobar el contrato.


### Correcciones de revisión

- Migración pendiente renumerada a V256 (develop llegó a V255); el CHECK rechaza segmentos `..`.
- Los títulos normalizados deben ser únicos dentro del manual.
- PUT y DELETE por número requieren `manual_version` en query; una versión anterior responde 409.
  La lectura y escritura usan una instantánea transaccional REPEATABLE_READ.
- DELETE `/help/routes/{audience}?title=...` permite eliminar rutas por título, incluidas huérfanas,
  con el mismo permiso de escritura. No depende del manual activo.
- Se mantiene la portada obligatoria y se explicita en OpenAPI: los consumidores deben adaptar
  sus PDFs. La compatibilidad con PDFs anteriores sin portada no se presume.
