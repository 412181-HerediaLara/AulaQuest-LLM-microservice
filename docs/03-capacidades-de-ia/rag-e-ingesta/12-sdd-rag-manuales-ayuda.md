# SDD — RAG de manuales de la plataforma (chatbot de ayuda)

> **Estado:** PROPUESTA. No hay código ni migración real escrita. El SQL de §6 es texto para
> revisión; el archivo Flyway se crea solo tras aprobación explícita (AGENTS.md §3.1).
> **Fecha:** 2026-11-05 · **Servicio:** `llm-service` (Tema 07) · **Plazo:** 24 días de margen,
> objetivo interno 3-4 días.
> **Skills aplicadas:** `tpi-adopt-organizations` (v2) y `tpi-adopt-permissions` (v2) del
> `.skill-hub/`. §4 y §5 recogen los ajustes que imponen.

## 1. Contexto y problema

La plataforma tiene varios roles que ven cosas distintas. Hace falta un chatbot de ayuda, en forma
de burbuja de chat disponible en cualquier pantalla, que explique **cómo se usa la plataforma**
(por ejemplo "cómo creo un curso nuevo", "cómo agrego alumnos") a alumnos, docentes y
administradores. Las respuestas salen de manuales en PDF, uno por rol como punto de partida.

No es el RAG de cursos (docs 01-11). El material de cursado y los manuales **nunca se mezclan**.

## 2. Decisiones tomadas en la conversación

| # | Tema | Decisión |
|---|---|---|
| 1 | Consumidores | Alumnos, docentes y administradores, desde una burbuja global de chat. |
| 2 | Independencia | RAG separado: endpoints, tablas y pipeline de consulta propios. No reacciona a eventos de Cursos ni consume AsyncAPI de material. |
| 3 | Visibilidad | Cada manual es visible solo para su rol (manual de docentes, solo docentes). |
| 4 | Formato | Solo PDF de texto simple. Sin imágenes, sin OCR, sin escaneados. |
| 5 | Volumen | Aprox. un manual por rol. Profundidad por definir. |
| 6 | Cambios | Esporádicos (cuatrimestral o por nuevas funcionalidades). |
| 7 | Citas | No se citan fuentes en las respuestas. |
| 8 | Roles | Un usuario tiene **un solo rol**. Los roles ven cosas distintas. |
| 9 | Conversación | Multi-turno, respondiendo según el hilo. El historial se borra al cerrar la sesión. |
| 10 | Alcance de respuestas | Estricto: solo temas de la plataforma, con rechazo adecuado fuera de ese tema. |
| 11 | Versionado | Subir una versión nueva **reindexa** y la reemplaza; **no se conservan versiones anteriores** ni se reactivan (decisión 17). |
| 12 | Migración Flyway | Aprobada por el usuario (sujeta a revisar el SQL de §6). |
| 13 | Alcance y carga de manuales | **Globales** (D1): un mismo juego para todas las organizaciones, con una audiencia por cada pack: STUDENT, PROFESSOR, GESTOR y ADMIN (D9). **Carga exclusiva por la plataforma (Opción A)** con `PLATFORM_SUPER_ADMIN` desde la consola `/platform` (D10). Se descarta la gestión desde el Backoffice de organización (`/admin`) y cualquier sección en el Dashboard. |
| 14 | Audiencia | Se determina por **permisos**, no por nombres de rol (decidido, D3). Ver §5.2. |
| 15 | Interfaz y ubicación frontend | **Gestión:** Consola de plataforma en `/platform/help-manuals` (`PLATFORM_SUPER_ADMIN`). **Interacción:** Burbuja flotante de chat global en `MainLayoutComponent` para usuarios autenticados. Ver §7.1. |

| 16 | Respuestas sin IA generativa | **Ningún modelo redacta la respuesta.** El chat busca la funcionalidad del manual que responde la pregunta y arma el mensaje con una **plantilla fija** y el texto del manual. Solo el *embedding* de la pregunta usa un modelo (por el AI Gateway, para entender sinónimos). Decidido el 2026-11-07. Ver §8.2 y §8.4. |

## 3. Alcance

**Dentro:** carga y versionado de manuales PDF, indexación, chat multi-turno filtrado por rol,
historial de sesión con vencimiento, rechazo fuera de tema, permisos y aislamiento por organización.

**Fuera:** implementación del frontend en este repositorio (la burbuja de chat y la pantalla de carga se implementan en `2026-PIV-TPI-FE` según §7.1), OCR e imágenes, citas, mezcla con el
RAG de cursos, ABM visual (posible etapa 2 sobre la misma API), traducciones.

## 4. Ajustes que impone la skill de organizaciones

La plataforma es multi-organización: nada cruza de una organización a otra. Estado del servicio:
ya existe `OrganizationScopeContext`, el header `X-Organization-Id` lo escribe el Gateway desde el
token firmado y `llm.conversations` ya lleva `organization_id` (V192). Ajustes sobre mi propuesta
anterior:

1. **Las tablas de sesión llevan `organization_id UUID NOT NULL`, sin default.** El valor sale del
   contexto de la request, nunca del body ni de un literal. Ningún constructor, `@PrePersist` ni
   seed asigna una organización; la fábrica la recibe como argumento y un test falla si se crea
   una entidad sin ella.
2. **Manuales globales: `organization_id` NULL es una excepción explícita.** Decidido: los manuales
   son globales (D1). La skill solo admite NULL para catálogos globales declarados, con un
   `CHECK` que lo pruebe y un índice único parcial `WHERE organization_id IS NULL`. Por eso §6
   modela `scope` y un `CHECK` que ata `scope` con la nulidad. Como la tabla de manuales es un
   catálogo de plataforma y no datos de una organización, **ninguna organización puede
   modificarlo**: solo el permiso de plataforma de §5.1. Queda registrada la excepción para que
   el dueño de organizaciones la ratifique en el PR (§12-D1). Ya que no hay manuales por
   organización, la tabla puede simplificarse en implementación (se conserva `scope` para no
   cerrar la puerta a manuales propios de una organización).
3. **Las cuentas de plataforma no tienen organización** y la skill dice que no llegan a datos de
   una organización salvo por un permiso de soporte auditado. Consecuencia: un admin de
   plataforma puede cargar manuales globales (catálogo), pero **no puede usar el chat** como
   usuario de una organización. Ver §12-D2.
4. **Las sesiones de chat:** otra organización, una sesión inexistente y una sesión de otro
   usuario responden el **mismo 404** de "no encontrada" (un 403 confirmaría que existe).
   Una sesión solo es accesible por quien la creó, dentro de su organización.
5. **Listados y búsquedas filtran por organización en la propia consulta SQL**, no después de
   cargar. La búsqueda vectorial filtra rol y alcance (global u organización) en el `WHERE`.
6. **Los ids que lleguen en el body se resuelven**, no se confían. El `sessionId` del body se
   busca en la fila persistida con su organización y usuario antes de usarse.
7. **Eventos:** esta capacidad **no publica ni consume eventos**. Si más adelante publicara
   alguno (por ejemplo auditoría de carga), llevará `organization_id` en header y envelope
   (global = `null` con `CHECK` en outbox).
8. **Contexto asíncrono:** el job que borra sesiones vencidas es una tarea de sistema que borra
   por `expires_at` entre todas las organizaciones; no consume datos de una organización para
   producir nada. Se documenta así y se cubre con un test. La **indexación del PDF** corre
   sincrónica en la request de carga (volumen chico), por lo que hereda el contexto sin worker.
9. **Archivos:** el PDF se guarda en base como `BYTEA` (patrón de `rag_documents`). Como no hay
   filesystem ni object store, no aplica la regla de clave con prefijo de organización; se
   declara en el PR.
10. **Migración:** corre sobre base vacía (test de migración). No hay backfill, no hay
    `UPDATE ... SET organization_id`, no hay literal de organización ni de TUP. No se agrega
    seed de desarrollo, así que no aplica `dev_organization_id`.
11. **Numeración:** la última migración vigente en `develop` es V214 y #440 (que mergea antes) ocupa V215–V217; la de este feature es **V220** (#444 y #446 ocupan V218 y V219 y mergean antes que esta PR) (era V211, renumerada al traer `develop`). Como aún no
    existe en `develop`, si cambia durante el PR se edita en el sitio (no se apilan migraciones).

## 5. Ajustes que impone la skill de permisos

El servicio ya usa `authz-starter-boot3` 0.2.0 y el patrón `@RequirePermission` (87 clases lo
usan; el prefijo de los códigos es `llm.<entidad>.<read|write>`).

### 5.1 Permisos nuevos (declarados en `registry/services.yml` de `tpi-system-compose`)

| Código | Acción | `scope` | `default_packs` | Uso |
|---|---|---|---|---|
| `llm.help-student.read` | read | organization | `STUDENT` | Chatear y recibir el manual de alumnos |
| `llm.help-professor.read` | read | organization | `PROFESSOR` | Ídem, manual de docentes |
| `llm.help-gestor.read` | read | organization | `GESTOR` | Ídem, manual de gestores |
| `llm.help-admin.read` | read | organization | `ADMIN` | Ídem, manual de administradores de organización |
| `llm.help-manual.read` | read | platform | `PLATFORM_SUPER_ADMIN` | Listar manuales y su estado de indexación |
| `llm.help-manual.write` | write | platform | `PLATFORM_SUPER_ADMIN` | Subir, versionar y retirar manuales |

**Verificado en `tpi-system-compose` (rama `origin/develop`, commit be0011e, 2026-11-04):**
packs vigentes `STUDENT`, `PROFESSOR`, `GESTOR`, `ADMIN` y, para cuentas de plataforma,
`PLATFORM_SUPER_ADMIN`. El bloque `llm-service` ya tiene `permissions:` con otros códigos `llm.*`
(`scope: organization`), ya tiene `users.authz.read` en `needs` y `organization_exempt`. Hay un
precedente de permiso de alumno exclusivo (`llm.my-budget.read` → `[STUDENT]`) que sigue el mismo
patrón. La rama local `main` del repo de compose está atrasada y no tiene ese bloque.

**Hallazgos sobre `scope: platform` (docs de compose en `origin/develop`):**
- `platform` es válido para permisos de otros servicios y solo se asigna a cuentas sin organización
  (`PLATFORM_SUPER_ADMIN`). El renderer solo rechaza usar el *segmento* `platform` fuera de Users.
- **Precedente en contra:** `backoffice.git.write` pasó de `platform` a `organization`
  (`docs/organization-git-rollout.md`): se le quitó a `PLATFORM_SUPER_ADMIN` "by design" y un
  operador de plataforma debe actuar a través de una cuenta `ADMIN`. Es decir, la plataforma
  se movió hacia que las cuentas de plataforma **no** operen rutas de servicios. Hay que
  confirmar con Identidad que el caso de los manuales globales (un catálogo, no datos de una
  organización) es una excepción aceptada.
- `ADMIN` cubre también `ORG_ADMIN` en `default_packs`, así que el manual de administradores
  alcanza a ambos.
- En `llm-service`, `CourseOrganizationGateFilter` solo actúa sobre rutas de curso: no bloquea por sí
  mismo una request sin organización a `/help/**`. Falta verificar el Gateway (no está en este
  checkout) y que `OrganizationScopeContext` y el starter admitan una cuenta de plataforma en los
  endpoints de carga.

**Verificado en `tpi-users` (rama `origin/develop`, commit 666bd6f5, 2026-11-04, solo lectura):**
- `FactoryPackSeeder` arma cada pack con la lista de `FactoryPack.java` más los códigos del catálogo
  cuyo `default_packs` lo nombra. Es solo aditivo: agrega cada par (pack, código) la primera vez y lo
  registra en `permission_catalog_seen_codes`, y nunca vuelve a agregar uno que un administrador quitó.
  Confirma que un código nuevo con `default_packs` no requiere migración en Users, solo redeploy.
- `PermissionCatalog` acepta `default_packs` de alcance `organization` solo para `STUDENT`,
  `PROFESSOR`, `GESTOR` y `ADMIN`; de alcance `platform`, solo para `PLATFORM_SUPER_ADMIN` y
  `PLATFORM_VIEWER`. Los seis permisos de la tabla caen dentro de lo admitido, y `scope: platform` es
  válido en el catálogo. Además exige `default_packs` ordenado, sin repetidos y sin claves extra.
- `ORG_ADMIN` comparte con `ADMIN` la misma lista de permisos (`adminPermissions()`), por lo que el
  manual de administradores alcanza a ambos.
- **Sigue sin responderse** si una cuenta `PLATFORM_SUPER_ADMIN` puede operar rutas de otros servicios
  ni cómo las enruta el Gateway. Es decisión de Identidad (§12-D10, §15).
- Users no tiene hoy ninguna referencia a estos permisos ni al asistente de ayuda: nadie de ese
  equipo está avisado todavía.

Reglas de la skill que se respetan:
- Tres partes en minúscula, la primera es el segmento del servicio (`llm`). Solo `read` y `write`.
- Un código de permiso **no** puede coincidir con un scope M2M. Los endpoints son solo de persona.
- `@RequirePermission(value=..., legacyRoles={...})` con `legacyRoles` reproduciendo la regla.
  Como el endpoint es nuevo, `legacyRoles` replica los roles esperados (§5.2).
- Los handlers y sus controladores **no son `final`** (el proxy del starter no los intercepta).
  Se agrega un test o regla ArchUnit.
- Código nuevo con `default_packs`: **no requiere migración en Users**; `FactoryPackSeeder` lo
  agrega tras un redeploy de Users. El orden obliga a mergear compose y redeployar Users
  **antes** que este servicio, o a salir en el mismo release. Con `authz.catalog-path` definido el
  servicio no arranca si falta un código, incluso en `off`.
- `AUTHZ_MODE` por defecto sigue en `off`; se pasa a `shadow` y luego `on` por variable de
  despliegue, con las diferencias de `authz.shadow.diff` revisadas una por una.

### 5.2 Audiencia determinada por permisos (decisión D3)

El acceso y la audiencia salen de los **permisos efectivos** que Users resuelve, no de nombres
de rol. Cada permiso `llm.help-<audiencia>.read` se asigna por `default_packs` a un solo pack, de
modo que la persona (que tiene un único rol) posee exactamente uno.

- **Autorización:** el endpoint de chat acepta cualquiera de los tres permisos.
- **Audiencia:** se calcula en el servicio probando los permisos en orden de privilegio
  (`admin` → `gestor` → `professor` → `student`) con `PermissionEvaluator.require(...)` de `authz-starter`
  y se queda con el primero que la persona posee. Se fija en `help_chat_sessions.audience` al
  abrir la sesión y se usa en el `WHERE` de la búsqueda. Nunca viene del body.
- **Ninguno o conflicto:** sin ninguno de los tres permisos → 403 con `ProblemDetail`. Como los
  `default_packs` no se solapan no debería haber más de uno; si llega a haberlo se usa el de mayor
  privilegio (nunca se mezclan audiencias en una misma búsqueda), y se registra un aviso.
- **Por qué así:** usa el mecanismo previsto por la skill, funciona igual en `off`, `shadow` y
  `on` (en `off` el starter cae a `legacyRoles`), y si Identidad reasigna packs, la audiencia
  sigue la asignación sin tocar este servicio. No depende de `X-User-Roles`.
- **A verificar al implementar:** la API pública de `authz-starter` 0.2.0 expone
  `require(identity, permiso, legacyRoles...)`, que lanza si no hay permiso. Se usa como sonda
  atrapando `PermissionDeniedException`. Si el starter ofreciera una consulta directa de
  "permisos efectivos" en una versión posterior, se cambia sin afectar al diseño. Cada sonda
  puede registrar un evento `authz.shadow.diff` en modo shadow; se cubre con un test.
- **Cuenta de plataforma** (sin organización): no posee estos permisos, así que no usa el chat
  (coherente con §4.3).

### 5.3 Pruebas obligatorias

- Un caso permitido y uno denegado por endpoint a través del filtro de seguridad (mínimo, no
  prueba suficiente).
- Matriz exhaustiva ruta → regla → permiso → packs, que falla si hay una ruta anotada ausente o
  una ruta de la matriz que desaparece.
- No aplica prueba con token de servicio: no hay endpoints M2M. Se deja test que verifica que un
  token de servicio **no** puede usar estos endpoints.

### 5.4 Decisiones de gobierno registradas (revisión del PR #437)

- **Quién usa qué (decisión de producto).** El administrador de plataforma (`PLATFORM_SUPER_ADMIN`) solo
  carga, edita y elimina manuales (`/v1/help/manuals`, exento de organización); **no usa el chat**. El chat
  (`/v1/help/chat`) lo usan las personas de una organización: alumnos, docentes, gestores y administradores de
  organización (audiencia `ADMIN`). Por eso el chat exige organización (`help_chat_sessions.organization_id`
  es `NOT NULL`) y no hay sesiones sin organización ni caso de uso que las requiera.
- **`curso_cohorte_id` en los chunks.** Excepción deliberada a la regla de partición por `curso_cohorte_id`:
  los manuales son un catálogo global de plataforma, sin curso ni cohorte, así que
  `help_manual_chunks` se particiona por manual, audiencia y estado.
- **Autorización del chat.** `@RequirePermission` admite un solo código y el catálogo cerrado en #361 define
  uno por audiencia (`llm.help-{student,professor,gestor,admin}.read`); no se crea un permiso común. El chat no
  lleva la anotación: `HelpAudienceResolver` exige cualquiera de los cuatro y responde 403 si no tiene ninguno
  (en `AUTHZ_MODE` activo y en el modo legacy). `PersonRoutePermissionsTest` lo registra como ruta
  autoautorizada.
- **Embeddings de manuales y de la pregunta.** El manual es global y no depende de la configuración de IA de
  ninguna organización: tanto la indexación como la pregunta del chat vectorizan siempre con el mismo modelo
  local del servidor (`multilingual-e5-base` en proceso, ONNX local, ADR-023; sin proveedor externo, key ni
  costo), a través del AI Gateway (`FixedModelEmbeddingService`). El modelo sale de configuración
  (`llm.provider.onnx-local.model-id`); no hay organización ni UUID configurado. El puerto es
  `LocalOnnxEmbeddingAdapter`, que invoca al adaptador `onnx-local` sin leer `model_deployments` ni usar
  credencial: no depende de ninguna fila de la base. Si ONNX no está habilitado (`LLM_ONNX_LOCAL_ENABLED`),
  la vectorización falla con `ModelUnavailableException` y el chat responde sin recuperar manuales.
  `llm.help.embedding.provider=fake` solo rige en `dev`/`test` (vectores determinísticos, sin ONNX).
- **Reaper.** Un solo hilo indexa. El reaper no falla un manual que espera su turno mientras otra indexación
  avanzó dentro del plazo; solo falla las indexaciones cuando ninguna avanza.
- **Tope de indexación.** Un PDF de más de 1000 páginas o un manual de más bloques que `llm.help.manuals.max-segments` (5000 por defecto)
  queda en `FAILED` con motivo claro, para acotar costo y tiempo del único hilo de indexación.

## 6. Modelo de datos propuesto (texto para revisión, NO ejecutado)

```sql
-- V220 (propuesta; ver §4.11). Esquema llm. Sin DEFAULT de organización, sin backfill, sin literales.

CREATE TABLE llm.help_manuals (
  id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  scope            VARCHAR(12)  NOT NULL CHECK (scope IN ('PLATFORM', 'ORGANIZATION')),
  organization_id  UUID,
  audience         VARCHAR(24)  NOT NULL,          -- STUDENT | PROFESSOR | GESTOR | ADMIN, alineado con los permisos de §5.2
  version          INT          NOT NULL CHECK (version >= 1),
  status           VARCHAR(12)  NOT NULL CHECK (status IN ('INDEXING','ACTIVE','RETIRED','FAILED')),
  file_name        VARCHAR(255) NOT NULL,
  file_size_bytes  BIGINT       NOT NULL,
  page_count       INT          NOT NULL DEFAULT 0,
  chunk_count      INT          NOT NULL DEFAULT 0,
  pdf_bytes        BYTEA        NOT NULL,
  failure_reason   VARCHAR(500),
  uploaded_by      UUID         NOT NULL,
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  activated_at     TIMESTAMPTZ,
  -- El par scope/organización se prueba en la base: un manual de organización sin organización
  -- falla fuerte; solo el catálogo global declarado puede tener organization_id NULL.
  CONSTRAINT help_manuals_scope_org_chk CHECK (
    (scope = 'PLATFORM'     AND organization_id IS NULL) OR
    (scope = 'ORGANIZATION' AND organization_id IS NOT NULL))
);

-- A lo sumo una versión ACTIVA por (alcance, audiencia). Parcial para soportar NULL.
CREATE UNIQUE INDEX help_manuals_one_active_platform_uk
  ON llm.help_manuals (audience) WHERE status = 'ACTIVE' AND organization_id IS NULL;
CREATE UNIQUE INDEX help_manuals_one_active_org_uk
  ON llm.help_manuals (organization_id, audience) WHERE status = 'ACTIVE' AND organization_id IS NOT NULL;
CREATE UNIQUE INDEX help_manuals_version_platform_uk
  ON llm.help_manuals (audience, version) WHERE organization_id IS NULL;
CREATE UNIQUE INDEX help_manuals_version_org_uk
  ON llm.help_manuals (organization_id, audience, version) WHERE organization_id IS NOT NULL;

CREATE TABLE llm.help_manual_chunks (
  id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  manual_id    UUID NOT NULL REFERENCES llm.help_manuals(id) ON DELETE CASCADE,
  page_number  INT  NOT NULL,
  chunk_index  INT  NOT NULL,
  content      TEXT NOT NULL,
  embedding    vector(768)             -- misma dimensión que rag_chunks (V28)
);
CREATE INDEX help_manual_chunks_manual_idx ON llm.help_manual_chunks (manual_id);
CREATE INDEX help_manual_chunks_hnsw_idx
  ON llm.help_manual_chunks USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);
-- Los chunks heredan alcance, organización y audiencia del manual padre (requireViaParent);
-- la búsqueda los une con help_manuals y filtra ahí.

CREATE TABLE llm.help_chat_sessions (
  id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID NOT NULL,                 -- sin default
  user_id          UUID NOT NULL,
  audience         VARCHAR(24) NOT NULL,          -- fijada al abrir la sesión, derivada de los permisos al abrir la sesión
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_activity_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at       TIMESTAMPTZ NOT NULL
);
CREATE INDEX help_chat_sessions_owner_idx ON llm.help_chat_sessions (organization_id, user_id);
CREATE INDEX help_chat_sessions_expiry_idx ON llm.help_chat_sessions (expires_at);

CREATE TABLE llm.help_chat_messages (
  id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  session_id  UUID NOT NULL REFERENCES llm.help_chat_sessions(id) ON DELETE CASCADE,
  role        VARCHAR(10) NOT NULL CHECK (role IN ('user','assistant')),
  content     TEXT NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX help_chat_messages_session_idx ON llm.help_chat_messages (session_id, created_at);
```

Notas de diseño:
- **Tablas separadas de `rag_documents`:** ese esquema exige `course_cohort_id NOT NULL`. Reutilizarlo obligaría a inventar una cohorte falsa (prohibido por AGENTS.md §3.2) y arriesgaría mezclar manuales con material de cursado.
- **Mensajes heredan la organización de la sesión** (`requireViaParent`); se deja constancia de la decisión.
- **Sin nueva función de modelo:** solo se usa la función `embedding` (vectores); no se usa `tutor` ni ninguna función generativa (decisión 16). No se toca el `CHECK` de `function_model_config`.
- **Estructura del manual en `help_manual_chunks`** (agregada el 2026-11-07, V220 editada en el lugar porque aún no está en `develop`): `group_number`, `group_title`, `feature_number` (ej. `12.2`), `feature_title` y `block_type` (`LOGICA`, `UBICACION`, `PROCEDIMIENTO`, `RESULTADO`, `ERRORES`), más el índice `(manual_id, feature_number)`. `help_chat_sessions` suma `last_feature_number`. La numeración es **propia de cada manual**; la clave de una funcionalidad es `(manual_id, feature_number)`.
- Tamaño máximo de PDF y de chunks: se parametriza con propiedades, con tope por defecto conservador (a definir en implementación).

## 7. API (cambia el contrato OpenAPI: requiere confirmación, AGENTS.md §3 "Consultar primero")

Prefijo del Gateway `/api/llm/v1/help`. Todos los errores en RFC 7807 (`ProblemDetail`); se
propagan `traceparent` y `X-Request-Id`.

| Método y ruta | Permiso | Descripción |
|---|---|---|
| `POST /help/manuals` (multipart: `file`, `audience`) | `llm.help-manual.write` | Recibe el PDF y responde **202** en `INDEXING`; indexa en segundo plano y, al terminar, reemplaza al manual activo. |
| `GET /help/manuals` | `llm.help-manual.read` | Lista manuales por audiencia, versión y estado; el frontend lo consulta hasta `ACTIVE` o `FAILED`. |
| `DELETE /help/manuals/{id}` | `llm.help-manual.write` | Borra un manual `FAILED`. El activo **no se puede retirar** (409) ni uno en `INDEXING` (409). |
| `POST /help/chat` (`sessionId?`, `message`) | cualquiera de `llm.help-{student,professor,gestor,admin}.read` | Envía un mensaje. Sin `sessionId` abre una sesión. Responde `sessionId` y el texto. |
| `DELETE /help/chat/{sessionId}` | cualquiera de `llm.help-*.read` | Cierra la sesión y borra el historial (el frontend lo llama al cerrar sesión). |
| `GET /help/features` | cualquiera de `llm.help-*.read` | Índice de guías del manual activo de la audiencia, agrupado por capítulo (lectura estructurada, sin RAG). |
| `GET /help/features/{featureNumber}` | cualquiera de `llm.help-*.read` | Detalle de una guía: ubicación, apartados en ítems, guías relacionadas y `route` (ruta de pantalla o `null`). `400` por formato, `404` si no existe. |
| `GET /help/routes?audience=` | `llm.help-manual.read` | Guías del manual activo con su ruta y las rutas huérfanas. Ver [16-sdd-rutas-de-pantalla-centro-de-ayuda.md](16-sdd-rutas-de-pantalla-centro-de-ayuda.md). |
| `PUT /help/routes/{audience}` | `llm.help-manual.write` | Upsert por lote, todo o nada; una entrada sin `route` borra la de esa guía. `422` por ruta inválida o guía inexistente. |
| `DELETE /help/routes/{audience}/{featureNumber}` | `llm.help-manual.write` | Borra la ruta de una guía. |

**Portada y audiencia (implementado).** `POST /help/manuals` lee la primera página del PDF: debe decir
«MANUAL DE AYUDA PARA ESTUDIANTES / DOCENTES / GESTORES / ADMINISTRADORES» y coincidir con la
`audience` elegida. Si no coincide, o no hay título reconocible, responde `400` antes de registrar
nada. Es una segunda barrera: la primera es el combobox del front, que no debe permitir cambiar la
audiencia al actualizar un manual.

**Chat (implementado).** Sin palabra clave la respuesta es la ruta en una línea más los pasos (el
propósito solo con «qué es»). Al ofrecer opciones se recuerda el apartado de la pregunta original, de
modo que elegir «2» responde solo eso; viaja en `help_chat_sessions.pending_options` como
`12.1,12.2|PROCEDIMIENTO`, sin migración.

Errores esperables: 400 (mensaje vacío o demasiado largo, PDF inválido, audiencia desconocida),
403 (sin permiso o rol no reconocido), 404 (sesión inexistente, ajena o de otra organización),
409 (indexación en curso del mismo rol, o intento de retirar el manual activo), 413 (PDF demasiado grande, 25 MB), 5xx controlado (proveedor LLM caído). Sin stacktraces ni datos sensibles.

### 7.1 Definición de interfaces en Frontend (`2026-PIV-TPI-FE`) — Opción A

Se adopta exclusivamente la **Opción A** para las interfaces de usuario en el frontend:

1. **Consola de Administración de Manuales (Plataforma):**
   - **Ubicación y ruta:** `/platform/help-manuals` montada en `src/app/features/organization/platform.routes.ts`.
   - **Acceso:** Protegida con `permissionGuard('manageHelpManuals', '/platform/access-denied')`, requiriendo permisos de plataforma (`llm.help-manual.read` y `write`).
   - **Navegación:** Entrada visible en `platformNavigation()` (`src/app/core/layout/navigation/navigation.ts`) dentro del menú lateral principal de la consola de plataforma, al mismo nivel que *Organizaciones*, *Cuentas*, *Permisos* y *Términos y condiciones*.
   - **Propósito:** Lista los 4 manuales (`STUDENT`, `PROFESSOR`, `GESTOR`, `ADMIN`), su versión actual, estado de indexación (`ACTIVE`, `INDEXING`, `FAILED`, `RETIRED`), fecha, cantidad de páginas/chunks, botón para subir una nueva versión del PDF (`POST /help/manuals`) y acción de retiro (`DELETE /help/manuals/{id}`).
   - **Exclusiones expresas:** No pertenece a `/dashboard` (pantalla de inicio del alumno/docente) ni al Backoffice de organización (`/admin`), dado que los manuales son un catálogo global no editable por una organización.

2. **Chatbot de Ayuda para Usuarios Finales:**
   - **Ubicación:** Widget flotante tipo burbuja de chat montado transversalmente en `src/app/core/layout/main-layout/main-layout.component.ts`.
   - **Acceso:** Disponible en cualquier pantalla protegida para los usuarios que posean su respectivo permiso `llm.help-*.read` según su audiencia.

## 8. Flujos

### 8.1 Carga y reemplazo (asíncrona)

Los manuales reales tienen 200 páginas o más (más de 1.000 bloques a vectorizar), así que la carga no espera
la indexación: un pedido síncrono superaría el timeout del Gateway.

1. **Pedido (síncrono, rápido):** validar permiso, identidad, audiencia, firma `%PDF` y tamaño (**25 MB**,
   `llm.help.manuals.max-file-size-bytes`). Si el rol ya tiene un manual en `INDEXING` → **409**. Se borra el
   intento `FAILED` anterior del rol, se crea la fila `INDEXING` con `version = max + 1` y se responde **202**.
2. **En segundo plano** (un hilo dedicado, de a un manual por vez):
   1. extraer el texto y leer la estructura (§8.4): un bloque por **funcionalidad y apartado**;
   2. pedir los embeddings al AI Gateway (M1) **por lotes** de 32 segmentos, con un reintento por lote. Un bloque
      largo se parte en tramos de hasta 1.500 caracteres y su vector es el promedio normalizado de los tramos;
      el texto se guarda y se muestra completo;
   3. cada lote anota `progress_at`.
3. **Reemplazo atómico:** en **una sola transacción** se borran los manuales anteriores del rol (y sus chunks,
   en cascada), se guardan los chunks nuevos y la fila pasa a `ACTIVE`. Mientras tanto el manual actual sigue
   respondiendo, así que nadie se queda sin ayuda durante una actualización.
4. **Fallo:** cualquier error (PDF ilegible o sin texto, sin la estructura esperada, funcionalidad repetida,
   embeddings) deja la fila en `FAILED` con `failure_reason` (el frontend la muestra); **el manual actual sigue
   activo**. El intento fallido se borra con la próxima carga del rol o con `DELETE /help/manuals/{id}`.
5. **Reaper:** una indexación en `INDEXING` que no avanza (`progress_at`) durante 15 minutos pasa a `FAILED`
   (servicio caído a mitad). Se mide el avance, no el tiempo total, para no matar una indexación larga pero sana.

No hay versiones anteriores ni reactivación: cada rol tiene a lo sumo un manual vigente. `RETIRED` queda en
el enum solo por compatibilidad con datos previos. Retirar el único manual activo está bloqueado: no tiene
beneficio (el chat quedaría sin manual) y se actualiza subiendo uno nuevo.

**Audiencia contra contenido:** el servicio no puede saber si el contenido del PDF corresponde a la audiencia
elegida. Se resuelve en el frontend con vista previa del PDF antes de subir y un diálogo de confirmación
("Vas a publicar «X.pdf» para la audiencia Administradores. Reemplaza al manual actual"). No hay validación
automática del contenido.

### 8.2 Chat (sin IA generativa)

1. Resolver identidad: usuario y organización desde los headers del Gateway, y audiencia desde los permisos (§5.2).
2. Sin `sessionId`: crear sesión (TTL de inactividad por defecto 30 min, configurable). Con
   `sessionId`: cargar por `(id, organization_id, user_id)`; si no existe o venció, 404.
3. **Guardarraíl de entrada:** mensaje vacío o excesivo (más de 2000 caracteres) → 400.
4. **Entender la pregunta con reglas** (`HelpQuestionAnalyzer`, sin modelo): apartado pedido por palabras
   clave, pedido de exploración ("qué puedo hacer") y número de funcionalidad escrito (ej. `12.2`).
5. **Elegir la funcionalidad**, en este orden:
   1. número escrito y existente en el manual de la audiencia;
   2. repregunta corta ("¿y si da error?") sobre `last_feature_number` de la sesión, sin buscar;
   3. búsqueda vectorial del embedding de la pregunta, filtrada en SQL por
      `status='ACTIVE' AND audience = :audiencia AND (organization_id = :org OR organization_id IS NULL)`;
      se agrupa por funcionalidad y se toma la mejor similitud.
6. **Rechazo sin más pasos** si la mejor similitud no llega al umbral (0,35, configurable): respuesta fija y
   amable que ofrece opciones ("Eso no lo encuentro en el manual de ayuda. Puedo ayudarte con el uso de la
   plataforma: contame qué querés hacer, o pedime «qué puedo hacer»…").
7. **Ambigüedad:** si otra funcionalidad queda a menos de 0,03 de la mejor (y sobre el umbral), se pregunta
   cuál con hasta 3 opciones **numeradas**, con su área. Las opciones se guardan en la sesión
   (`pending_options`); el mensaje siguiente puede elegir una con «1», «la segunda», «la última» o nombrándola
   («la de alertas»). Cualquier otro mensaje las descarta y se trata como pregunta nueva.
   Una repregunta ("¿y si da error?") se queda en la funcionalidad anterior solo si casi no nombra un tema nuevo
   (a lo sumo una palabra con contenido propio) y la búsqueda no encuentra algo mejor; "¿cómo creo un curso?"
   siempre busca. Para abandonar la funcionalidad anterior, la nueva debe superarla por al menos 0,05 de
   similitud. Los verbos con pronombre pegado («guardarlo»), los verbos livianos («dar») y las palabras de intención
   («encuentro», «error») no cuentan como tema.
   Si la persona escribe un número de funcionalidad que no existe en su manual y casi nada más, se le dice
   «No encontré la funcionalidad N.M en el manual» en vez de buscar al azar.
8. **Exploración:** "qué puedo hacer" lista las funcionalidades del área más cercana o, si no hay
   coincidencia, las áreas disponibles. No depende del umbral. Con manuales grandes el índice muestra las
   primeras 10 líneas y «…y N más»; para el resto se pide por tema o por número. Los índices no se cortan.
9. **Armar el mensaje** (`HelpAnswerComposer`) con plantilla fija y el texto del manual, según el apartado:
   completa = Cómo funciona (solo el propósito) + Dónde encontrarlo + Paso a paso; un solo apartado si
   la pregunta lo pide (errores, ubicación, resultado, lógica). Cierra con una invitación a ver otros
   apartados. **Humanización sin IA:** la apertura ("Claro, te cuento sobre…", "Dale, mirá cómo funciona…") y
   el cierre tienen varias variantes; se elige con una regla fija derivada del texto de la pregunta, así la
   misma pregunta recibe siempre la misma frase y es testeable.
   **Cortesía:** un mensaje que es solo un saludo, un agradecimiento, una despedida o una pregunta sobre el
   asistente ("¿quién sos?") recibe una respuesta propia (`HelpConversationCues`, por reglas) sin buscar en el
   manual. Si el mensaje trae además una consulta, se trata como consulta.
   **Largo:** una respuesta no supera ~600 caracteres (`llm.help.chat.max-answer-chars`). Se corta en un límite de
   párrafo, línea u oración y termina con «Escribí «seguir» y te cuento el resto». El resto se guarda en la sesión
   (`pending_continuation`) y «seguir», «sí» o «dale» lo muestra (también en partes si hace falta).
10. Persistir turno de usuario y de asistente, extender `expires_at` y guardar `last_feature_number`
    (las respuestas de aclaración, exploración y rechazo no lo cambian).
11. Devolver `sessionId` y texto. No hay prompt de sistema ni invocación a modelos generativos.

### 8.3 Fin de sesión

- Cierre explícito: el frontend llama `DELETE /help/chat/{id}` al hacer logout.
- Respaldo: job periódico borra sesiones con `expires_at < now()`. No depende de eventos de
  Identidad. Así se cumple "al cerrarse la sesión se borra el historial" aun si el logout no llega.

### 8.4 Estructura esperada del manual

Cada manual (uno por audiencia) tiene tres niveles. **La numeración es propia de cada manual**; los manuales
de otros roles pueden usar los mismos números para cosas distintas, y no se cruzan.

| Nivel | Ejemplo | Cómo se detecta |
|---|---|---|
| Grupo (área o microservicio) | `12. Monitoreo, reportes…` | `N. Título`, número mayor al del grupo anterior, fuera del apartado «Procedimiento» |
| Funcionalidad | `12.2 Configurar umbrales…` | `N.M Título` |
| Apartado | `3. Procedimiento Paso a Paso` | uno de los cinco títulos fijos, **por nombre** |

Los cinco apartados: Lógica del Sistema y Reglas de Negocio, Ubicación en la Interfaz, Procedimiento Paso a Paso,
Resultado Esperado y Estados del Sistema, Errores Comunes, Límites y Reversibilidad. Los grupos no tienen por qué
ser correlativos. El parser une las líneas cortadas por el ancho de página, descarta los números de página y
numera los pasos si el PDF perdió la numeración. Una funcionalidad puede empezar en una página y terminar en otra.
Un PDF sin ninguna funcionalidad con apartados se rechaza con 422.
Reglas del parser (agregadas tras revisar casos borde): un título de grupo solo se acepta si lo sigue una
funcionalidad del mismo grupo (así una lista numerada dentro de un apartado no se toma por un grupo); una
clave de funcionalidad repetida se rechaza con 422; las primeras y últimas líneas que se repiten en la mayoría de
las páginas (encabezados y pies, ej. "Página 3 de 20") se descartan, con al menos 3 páginas.

Hallazgos con el manual real de administradores (24 funcionalidades, 20 páginas): PDFBox no conserva las
líneas en blanco, así que los **subtítulos dentro de «Procedimiento»** («Recordatorio a un alumno», «Etapa 1: …»)
se reconocen por forma (línea corta, de a lo sumo 60 caracteres, que abre un párrafo y no termina en puntuación):
se muestran como línea propia y la numeración de los pasos **reinicia** después de cada uno. Una **lista dentro de
un paso** (línea que termina en «:» seguida de ítems que terminan en «;» y un último ítem con «.») se muestra como
viñetas sin numerar. Los pasos se numeran en orden aunque el PDF haya perdido la numeración.

Errores del pedido de carga: 400 (PDF vacío, sin firma `%PDF` o audiencia desconocida), **413** (supera 25 MB),
**409** (el rol ya tiene una indexación en curso o compite por la versión). Los errores de contenido (PDF sin texto,
sin estructura o con una funcionalidad repetida) ya no son un código HTTP: la carga se acepta y el manual termina en
`FAILED` con su `failure_reason`. La carga exige la identidad del usuario (`X-User-Id`): sin ella se rechaza en vez
de registrar un autor inventado.

## 9. Seguridad y abuso

- El aislamiento por rol y organización se aplica **en SQL**, no en el prompt: ningún chunk de
  otra audiencia llega al contexto del modelo.
- Mitigación de inyección de prompt: el contenido de los manuales y del usuario se delimita como
  datos; no hay prompt de sistema: ningún texto del usuario se interpreta como instrucción, solo se usa para buscar. Los manuales son material
  controlado por administradores, no por usuarios finales.
- Límite de longitud de mensaje y de turnos de historial. Limitación de tasa por usuario
  (pendiente de definir si ya existe un mecanismo común, §12-D6).
- Se respeta el consumo/moderación existentes del AI Gateway; este SDD no los modifica.

## 10. Plan de trabajo (3-4 días)

| Día | Entrega |
|---|---|
| 0 | Aprobación del SDD, del SQL, del contrato y de §12. Registro de permisos en compose (PR de plataforma). |
| 1 | Migración V220, dominio, repositorios JDBC, carga/versionado e indexación. |
| 2 | Búsqueda filtrada, chat multi-turno, rechazo fuera de tema, job de vencimiento. |
| 3 | Permisos, ProblemDetail, tests (éxito, 400, 403, 404, 5xx), matriz de permisos, cobertura ≥90%. |
| 4 | Margen y gate completo (`git diff --check`, `clean compile`, `verify`, `jacoco:report`), contrato OpenAPI. |

Hay dependencias externas a este repo que pueden pesar más que el código y cuya duración no
controlamos: el PR de permisos en `tpi-system-compose` y el redeploy de Users deben ir **antes** (§5.1).

## 11. Estrategia de pruebas

- Unitarias: reglas de versión/activación, selección de audiencia, rechazo por umbral, TTL.
- Integración con Testcontainers (Postgres + pgvector): migración sobre base vacía, índices
  únicos parciales, búsqueda con filtro de audiencia y alcance, unicidad de versión activa.
- Seguridad: permitido/denegado por endpoint; sesión ajena y de otra organización → mismo 404;
  alumno nunca recibe chunks de la audiencia docente; token de servicio rechazado; entidad sin
  organización falla.
- Fallos: PDF corrupto, sin texto, proveedor de embeddings caído (la versión anterior sigue
  activa), proveedor LLM caído (5xx controlado, sin guardar turno huérfano).
- Gate de calidad del repo (Checkstyle, PMD, cobertura 90%) sin modificar reglas.

## 12. Decisiones abiertas

| ID | Pregunta | Recomendación |
|---|---|---|
| D1 | ~~Global o por organización~~ | **Resuelta: global.** Queda ratificar la excepción `organization_id NULL` con el dueño de organizaciones (Identidad) en el PR. |
| D2 | Un admin de plataforma (sin organización), ¿usa el chat? | Recomendado: no en la etapa 1. Si hace falta, es decisión de Identidad. |
| D3 | ~~Mapeo de roles~~ | **Resuelta: por permisos** (§5.2). Los packs reales ya están verificados (§5.1). |
| D9 | ~~¿GESTOR tiene manual propio?~~ | **Resuelta: sí.** Cuatro audiencias: STUDENT, PROFESSOR, GESTOR, ADMIN. |
| D10 | ~~Quién carga manuales y ubicación de interfaz~~ | **Resuelta: exclusivamente la plataforma (Opción A)** (pack `PLATFORM_SUPER_ADMIN`, `scope: platform`) desde la consola de plataforma (`/platform/help-manuals`). Queda descartado el Plan B (`/admin` con `ADMIN` y cualquier sección en el Dashboard), ya que los manuales son globales y no deben depender de ninguna organización. Resta confirmar con Identidad/Gateway el enrutamiento de requests sin `X-Organization-Id` para este prefijo (§5.1, §7.1, §15). |
| D11 | ~~Reactivar versiones, retención, retirar el único activo, respuestas largas, saludos, opciones por número, carga asíncrona, audiencia contra contenido~~ | **Resueltas (2026-11-07):** sin versiones anteriores ni reactivación; retirar el activo se bloquea (409); respuestas de ~600 caracteres con «seguir»; chat humanizado sin IA; opciones numeradas elegibles por número; carga asíncrona (202) por manuales de 200+ páginas; audiencia confirmada en el frontend con vista previa. Ver §8.1 y §8.2. |
| D4 | TTL de inactividad (30 min) y cantidad de turnos de historial. | 30 min, últimos 6 turnos; configurables. |
| D5 | ¿Función de modelo propia `help` o reutilizar `tutor`/`embedding`? | Reutilizar (sin tocar `function_model_config`). |
| D6 | Limitación de tasa del chat. | Reusar el mecanismo común si existe; si no, límite simple por usuario. |
| D7 | Tamaño máximo del PDF y de cada manual. | **25 MB** (manuales de 200+ páginas); configurable en `llm.help.manuals.max-file-size-bytes`. Ajustar con el peso real de los PDFs. |
| D8 | Cambio de contrato OpenAPI (nueva sección `help`, versión menor, solo agrega rutas). | Lo aprueba el usuario (AGENTS.md §3, «Consultar primero»). El contrato es de Tema 07, así que no requiere permiso de otro equipo; sí hay que **avisar** al equipo del frontend Angular (consume la API) y a quien mantiene el Gateway/compose (matriz de rutas y permisos). |

## 13. Riesgos

- **Dependencia de Identidad/plataforma** (permisos y roles): mayor riesgo del plazo. Mitigación:
  pedir el PR de compose el día 0 y desarrollar con `AUTHZ_MODE=off`.
- **Calidad del PDF:** tablas y capturas se pierden en la extracción. Mitigación: PDF simple de
  texto, validación de contenido mínimo (422), y revisión de una consulta de prueba por manual.
- **Estricto vs. útil:** un umbral de similitud muy alto rechaza preguntas válidas. Mitigación:
  umbral configurable y conjunto de preguntas de calibración por rol.

## 14. Referencias

- [`08-alcance-por-unidad-del-tutor.md`](08-alcance-por-unidad-del-tutor.md) — alcance del tutor.
- [`11-sdd-reemplazo-atomico-y-diagnosticos-rag.md`](11-sdd-reemplazo-atomico-y-diagnosticos-rag.md) — patrón de reemplazo atómico reutilizado.
- `V28__tutor_conversations_and_rag.sql` — esquema vectorial base.
- `V192__tutor_conversation_organization_scope.sql` — antecedente de `organization_id` en conversaciones.
- `.skill-hub/tpi-adopt-organizations.md`, `.skill-hub/tpi-adopt-permissions.md`.

## 15. Issues propuestas a otros equipos (borradores)

Las issues son borradores para que una persona las revise y las publique. Nada de esto se envió.
Orden de despliegue: **compose → Users → `llm-service`** (§5.1).

### 15.1 Issue para `tpi-system-compose` (plataforma)

**Título:** `feat(registry): permisos del asistente de ayuda de llm-service`

**Contexto.** `llm-service` (Tema 07) va a sumar un asistente de ayuda, una burbuja de chat que
responde cómo usar la plataforma a partir de manuales en PDF. Hay un manual por tipo de usuario:
alumno, docente, gestor y administrador. Los manuales son un catálogo global (no pertenecen a
ninguna organización) y los carga la plataforma. Para eso necesita permisos de persona nuevos. El
servicio ya usa `authz-starter` y ya tiene `users.authz.read` en `needs`.

**Pedido.** Agregar al bloque `permissions:` de `llm-service` en `registry/services.yml`:

```yaml
    - code: llm.help-student.read
      label: "Ayuda: asistente para alumnos"
      label_en: "Help: student assistant"
      description: "Usar el asistente de ayuda con el manual de alumnos."
      description_en: "Use the help assistant with the student manual."
      scope: organization
      default_packs: [STUDENT]
    - code: llm.help-professor.read
      label: "Ayuda: asistente para docentes"
      label_en: "Help: professor assistant"
      description: "Usar el asistente de ayuda con el manual de docentes."
      description_en: "Use the help assistant with the professor manual."
      scope: organization
      default_packs: [PROFESSOR]
    - code: llm.help-gestor.read
      label: "Ayuda: asistente para gestores"
      label_en: "Help: manager assistant"
      description: "Usar el asistente de ayuda con el manual de gestores."
      description_en: "Use the help assistant with the manager manual."
      scope: organization
      default_packs: [GESTOR]
    - code: llm.help-admin.read
      label: "Ayuda: asistente para administradores"
      label_en: "Help: administrator assistant"
      description: "Usar el asistente de ayuda con el manual de administradores."
      description_en: "Use the help assistant with the administrator manual."
      scope: organization
      default_packs: [ADMIN]
    - code: llm.help-manual.read
      label: "Manuales de ayuda: ver"
      label_en: "Help manuals: view"
      description: "Listar los manuales de ayuda de la plataforma y su estado de indexación."
      description_en: "List the platform help manuals and their indexing status."
      scope: platform
      default_packs: [PLATFORM_SUPER_ADMIN]
    - code: llm.help-manual.write
      label: "Manuales de ayuda: administrar"
      label_en: "Help manuals: manage"
      description: "Subir, versionar y retirar los manuales de ayuda de la plataforma."
      description_en: "Upload, version and retire the platform help manuals."
      scope: platform
      default_packs: [PLATFORM_SUPER_ADMIN]
```

Luego correr `scripts/render-registry.sh` y `scripts/render-registry.sh --check`, y commitear
`registry/generated/*` junto con `services.yml` (no se editan a mano).

**Criterios de aceptación**
- El renderer acepta los seis códigos (tres partes, segmento `llm`, ninguno igual a un scope de `offers`).
- `permissions.json` los incluye y `--check` pasa.
- No cambian `offers` ni `needs` de `llm-service`.

**Preguntas a responder en la issue**
1. ¿El Gateway enruta a `/api/llm/**` las requests de una cuenta de plataforma (sin
   `X-Organization-Id`) cuando el permiso es `scope: platform`?
2. ¿Hace falta alguna entrada en la matriz de rutas u organizaciones para el prefijo
   `/api/llm/v1/help`, o alcanza con el enrutado actual de `/api/llm/**`?
3. El diseño se enfoca exclusivamente en la **Opción A** (`scope: platform` para `PLATFORM_SUPER_ADMIN`),
   gestionado desde la consola `/platform/help-manuals`, descartando que un administrador de organización
   gestione manuales globales. ¿Se ratifica que `scope: platform` es aceptado para las rutas de manuales de `llm-service`?

**Dependencias.** Mergear antes que el PR de `llm-service`. Con `authz.catalog-path` definido el
servicio no arranca si falta un código del catálogo, ni siquiera en `AUTHZ_MODE=off`.

### 15.2 Issue para Users (Identidad y Usuarios)

**Título:** `chore(authz): redeploy y confirmaciones por nuevos permisos llm.help-*`

**Contexto.** Los seis permisos de la issue de compose son códigos nuevos con `default_packs`.
Según el código actual de Users, `FactoryPackSeeder` arma cada pack con `FactoryPack` más los
`default_packs` del catálogo y solo agrega, nunca quita; por eso no hace falta una migración. Igual
necesitamos coordinar el despliegue y tres confirmaciones.

**Pedido**
1. Redeployar Users **después** de mergear el PR de compose y **antes** de `llm-service`.
2. Confirmar que, tras el redeploy, los packs reciben estos permisos:
   - `STUDENT` → `llm.help-student.read`
   - `PROFESSOR` → `llm.help-professor.read`
   - `GESTOR` → `llm.help-gestor.read`
   - `ADMIN` y `ORG_ADMIN` → `llm.help-admin.read`
   - `PLATFORM_SUPER_ADMIN` → `llm.help-manual.read` y `llm.help-manual.write`
3. Confirmar que cada persona de una organización tiene **un solo pack** de los cuatro.
   `llm-service` decide qué manual mostrar según cuál de los permisos `llm.help-*.read` posee la
   persona, y responde 403 si no tiene ninguno. Si alguien tiene packs combinados, se usa el de
   mayor privilegio y se registra un aviso.

**Preguntas a responder en la issue**
1. Los manuales son un catálogo global sin organización, cargado por la plataforma, y `llm-service`
   los guarda con `organization_id NULL` y un `CHECK` que lo respalda. La regla de organizaciones
   solo admite NULL para catálogos globales declarados. ¿Se ratifica esta excepción?
2. ¿Una cuenta `PLATFORM_SUPER_ADMIN` puede ejecutar `POST /api/llm/v1/help/manuals` con un
   permiso `scope: platform`, sin organización? ¿Hace falta un grant de soporte auditado?
3. ¿Un `PLATFORM_SUPER_ADMIN` necesita usar el chat de ayuda? En esta etapa no lo contemplamos: no
   tiene organización, así que no accedería a las sesiones de una organización.

**Criterios de aceptación**
- Un token de cada pack, a través del Gateway, obtiene 200 en `POST /api/llm/v1/help/chat` con su
  propia audiencia, y los demás packs reciben 403.
- `PLATFORM_SUPER_ADMIN` puede subir un manual y ningún pack de organización puede.
- Tras el redeploy de Users no queda ningún `authz.shadow.diff` sin explicar al correr
  `llm-service` en `AUTHZ_MODE=shadow`.

### 15.3 Tarea / Issue para Frontend (`2026-PIV-TPI-FE`) — Tema 07 (Opción A)

**Título:** `feat(platform): consola de administración de manuales de ayuda y widget de chat global`

**Contexto.** La administración de los manuales en PDF pertenece al rol `PLATFORM_SUPER_ADMIN` y
se aloja en la consola de plataforma (`/platform`), mientras que el chatbot multi-turno es utilizado
por alumnos, docentes y administradores desde una burbuja flotante transversal. Ambas partes son
desarrolladas por el equipo de Tema 07 en el repositorio frontend compartido.

**Alcance técnico en el frontend:**
1. **Administración de manuales (`/platform/help-manuals`):**
   - Pantalla que consume `GET /api/llm/v1/help/manuals`, `POST /api/llm/v1/help/manuals` y `DELETE /api/llm/v1/help/manuals/{id}`.
   - Montada en `src/app/features/organization/platform.routes.ts` bajo `permissionGuard('manageHelpManuals', '/platform/access-denied')`.
   - Agregada a `platformNavigation()` en `src/app/core/layout/navigation/navigation.ts` como entrada de primer nivel.
   - Declaración de la capability `manageHelpManuals` en `src/app/core/services/permissions.service.ts` atada a `llm.help-manual.read` y `llm.help-manual.write`.
   - Cero presencia en `/dashboard` ni en `/admin` (Backoffice de organización).
2. **Burbuja flotante de chat:**
   - Componente flotante en `src/app/core/layout/main-layout/main-layout.component.ts`.
   - Consume `POST /api/llm/v1/help/chat` y `DELETE /api/llm/v1/help/chat/{sessionId}`.
   - Activada solo para usuarios autenticados que posean un permiso `llm.help-*.read`.

**Dependencias.** Requiere que la API `/api/llm/v1/help/**` esté desplegada y enrutada por el Gateway.

### 15.4 Seguimiento sugerido

| Paso | Quién | Dependencia |
|---|---|---|
| Publicar las issues para compose y Users | Persona del equipo g03 | — |
| PR de permisos y `render-registry` | Plataforma | Respuestas 1-3 de §15.1 |
| Redeploy de Users | Identidad | PR de compose mergeado |
| Desarrollo en `llm-service` con `AUTHZ_MODE=off` | g03 | Puede avanzar en paralelo |
| Paso a `shadow` y luego `on` | g03 + Identidad | Users redeployado |
| Desarrollo frontend en `2026-PIV-TPI-FE` (§15.3) | g03 (Tema 07) | API desplegada en Gateway |

## 16. Mensaje para el equipo de Frontend (cambios de la carga y del chat)

> **Asunto:** Manuales de ayuda — la carga ahora es asíncrona, no hay versiones viejas y el chat trae novedades
>
> **1. `POST /api/llm/v1/help/manuals` ahora responde `202`** (antes `201`) con el manual en `status: "INDEXING"`.
> La indexación sigue en segundo plano (un manual de 200 páginas tarda más que un pedido HTTP).
> - Mostrar el manual como "Indexando…" y **consultar `GET /api/llm/v1/help/manuals` cada 3-5 s** hasta que el
>   estado sea `ACTIVE` o `FAILED`. Dejar de consultar al salir de la pantalla.
> - En `FAILED` mostrar `failure_reason` (explica qué estructura falta o qué funcionalidad se repite). El manual
>   anterior **sigue activo**; el intento fallido se borra con la próxima subida o con el botón "Descartar"
>   (`DELETE`, solo para `FAILED`).
> - Errores del pedido: `400` (no es un PDF), `413` (más de **25 MB**), `409` (ese rol ya tiene una indexación en
>   curso: deshabilitar "Subir" mientras haya una fila `INDEXING` de la misma audiencia).
>
> **2. No hay versiones anteriores ni "reactivar".** Subir un PDF **reemplaza** al actual cuando termina de
> indexar. Sacar la acción "Retirar" del manual `ACTIVE`: `DELETE` sobre un manual activo devuelve `409` con el
> mensaje a mostrar ("Para actualizarlo, subí un manual nuevo"). Dejar `DELETE` solo para filas `FAILED`.
>
> **3. Antes de publicar, confirmar la audiencia.** El servicio no puede saber si el contenido del PDF
> corresponde a la audiencia elegida. Pedimos al front:
> 1. al elegir el archivo, **vista previa local** (`URL.createObjectURL(file)` en `<iframe>`/`<object>`), sin subirlo;
> 2. un diálogo de confirmación: *«Vas a publicar «manual.pdf» para la audiencia **Administradores**. Reemplaza al
>    manual actual. ¿Confirmás?»*, y solo entonces el `POST`.
> Ya subido, `GET /help/manuals/{id}/file` sigue sirviendo el PDF (también en `INDEXING`).
>
> **4. Chat (`POST /help/chat`): el contrato no cambia, pero el texto sí.**
> - Una respuesta larga llega cortada (~600 caracteres) y termina con «Escribí «seguir»…». Si el usuario escribe
>   «seguir» llega el resto. No hace falta botón, pero podés agregar un chip "Seguir".
> - Si el asistente ofrece opciones, vienen numeradas (`1) … 2) …`); se elige escribiendo «1», «la segunda» o el
>   nombre. Chips con "1", "2", "3" mejoran la experiencia.
> - Saludos, gracias y despedidas tienen respuesta propia. Renderizar `\n` como saltos de línea.
> - Sesión inexistente o vencida → `404`: abrir una sesión nueva y reenviar el mensaje.
