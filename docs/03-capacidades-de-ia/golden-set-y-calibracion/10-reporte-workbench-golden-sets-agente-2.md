# Reporte Agente 2 — Golden Sets, casos, ingesta y proposiciones para el Workbench

> **Nota 2026-10-10 (histórico):** los headers `X-Delegated-User` y `X-Teacher-Course-Ids` y la
> validación de elegibilidad contra el catálogo de desafíos descritos abajo fueron **reemplazados**: el humano
> va en `X-User-Id`/`X-User-Roles`, el M2M en `X-Service-Id`/`X-Service-Scopes` (excluyentes), y la pertenencia
> docente se consulta a Cursos con `client_credentials`. El texto original se conserva como registro.

> **Rol:** Agente 2 de OpenCode — Golden Sets y casos de prueba.
> **Objeto:** relevamiento exhaustivo de documentación, contrato OpenAPI y código Java del
> `llm-service` para diseñar e implementar un **workbench de testing/operación** del backend.
> **Rama de trabajo:** `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`.
> **Fecha:** 2026-10-04.
> **Fuentes primarias leídas:** `docs/contracts/llm-service.openapi.yaml` (v2.0.0),
> `docs/03-capacidades-de-ia/golden-set-y-calibracion/02-especificacion-funcional.md`,
> `.../historias/ep-03/**` (ciclo de vida del Golden Set), `.../historias/ep-06/**` (evaluación,
> score y auditoría), servicios y adaptadores `app/src/main/java/.../llm/**`, migraciones Flyway
> `V1`, `V2`, `V8`, `V10`, `V11`, `V12`, `V16`, integración `app/src/test/java/.../it/**`.

---

## 0. Resumen ejecutivo

El `llm-service` implementa el ciclo de vida de **Golden Sets versionados por curso**, la **carga
manual / importación por lote / minería de interacciones reales / generación sintética** de casos, y
la **propuesta de actualización** cuando se publica una nueva versión base institucional. Toda la
superficie está bajo el prefijo privado `/api/llm` (`app.api.private-path`), detrás del API Gateway, y
requiere identidad M2M + rol docente del curso.

Hechos salientes para el workbench:

1. **No existe una GUI en este checkout.** El README referencia `labs/angular/llm-workbench/` (Angular 21 de
   referencia), pero la carpeta **no está presente** en esta rama. Este reporte define qué debe
   construir/verificar esa UI.
2. **El dominio está completamente persistido** (`golden_set_families`, `golden_set_versions`,
   `golden_set_cases`, `import_batches`, `import_rows`) con constraints e inmutabilidad por trigger.
3. **Hay datos semilla** para operar sin backend de negocio: el perfil `workbench` siembra 3 rúbricas
   publicadas y 3 Golden Sets de curso publicados (`WorkbenchCalibrationSeed`), y los servicios de
   interacciones elegibles y de propuestas sintéticas devuelven **fixtures fijos**.
4. **El batch import tiene 4 fases** (`create → validate → patch row → commit`) con manejo de errores
   fila por fila (`errors[]` por fila y estado `VALID`/`INVALID`), commit atómico (todo o nada).
5. **Existen divergencias contrato↔implementación** que el workbench debe conocer (ver §7); las más
   importantes: `GoldenSetVersion` vs `GoldenSetDetail`, `CourseGoldenSetVersion` con/sin `cases`,
   `PATCH row` que responde 200 en vez de 204, `Idempotency-Key` sólo exigido en import-create, y
   replay con clave repetida que devuelve 422 en vez del lote existente.

---

## 1. Ciclo de vida de Golden Sets

### 1.1 Modelo de dos capas: base institucional (PLATFORM) vs curso (COURSE)

Una familia de Golden Set (`golden_set_families`) tiene `scope ∈ {PLATFORM, COURSE}` con CHECK que
obliga a que `PLATFORM ⇒ course_id IS NULL` y `COURSE ⇒ course_id IS NOT NULL`. Cada familia tiene
versiones correlativas (`golden_set_versions.version_no`, `UNIQUE(family_id, version_no)`).

Estados de versión (`version_state`): **`DRAFT` → `PUBLISHED` → `SUPERSEDED`**.

- `DRAFT`: editable (casos agregables/editables).
- `PUBLISHED`: inmutable y apta para calibrar.
- `SUPERSEDED`: inmutable, conservada para reproducibilidad histórica.

La inmutabilidad de publicadas está garantizada por trigger `golden_set_versions_immutable`
(`prevent_published_version_mutation()`) y por el WHERE `state='DRAFT'` de toda mutación. Los casos de
una versión publicada tampoco se pueden editar (los UPDATE/DELETE de `golden_set_cases` filtran por
versión DRAFT).

> **Nota documental:** `02-especificacion-funcional.md` §4 muestra `PUBLISHED → DRAFT` (crear versión
> siguiente) y `PUBLISHED → SUPERSEDED` (publicar sucesora). La implementación **no transiciona a
> `SUPERSEDED`** explícitamente en el código Java leído (no hay `UPDATE ... state='SUPERSEDED'` en
> `CourseGoldenSetRepository`); el estado existe en el enum y en los modelos, pero el pasaje a
> `SUPERSEDED` no se observa implementado en este checkout. Queda como punto a verificar contra el
> workflow de publicación institucional.

### 1.2 Golden Set Base Institucional

- Se mantiene vía el flujo institucional (familia `scope='PLATFORM'`, `course_id=null`). En este
  checkout **no hay controller layer de Golden Set base**; la base se administra por el workflow
  institucional y por las migraciones/flujo de rúbrica.
- Al publicarse una **nueva versión base**, `GoldenSetUpdateProposalService.proposeForPublishedBase`
  (disparado por el workflow de publicación de la base) hace dos cosas:
  1. `expirations.expireByGoldenSet(familyId)` — expira calibraciones de curso ligadas a la familia
     base anterior;
  2. `proposals.createForPublishedBase(baseVersionId)` — crea **una propuesta por curso elegible**
     (`golden_set_update_proposals`) sin tocar el Golden Set del curso.
- **Elegibilidad de la propuesta** (SQL de `createForPublishedBase`): el curso debe tener una versión
  cuyo `based_on_version_id` apunte a una versión base **anterior** de la misma familia PLATFORM, y
  que aún no haya copiado la nueva base. `ON CONFLICT (course_id, base_version_id) DO NOTHING` ⇒ no se
  duplica la propuesta.

### 1.3 Golden Set de Curso — operaciones del ciclo

Todas las rutas cuelgan de `/api/llm/courses/{courseId}/golden-sets`.

| Operación | Método/Path | Servicio | Semántica |
|---|---|---|---|
| **Copiar desde base** | `POST /copy-from-base/{baseVersionId}` | `copyFromPublishedBase` | Toma una versión **PLATFORM publicada** y crea **familia COURSE nueva** + versión 1 DRAFT con copia profunda de casos. |
| **Crear borrador vacío** | `POST /golden-sets` | `createDraft` | Crea familia COURSE + versión 1 DRAFT sin casos. Nombre obligatorio. |
| **Listar** | `GET /golden-sets` | `list` | Versiones COURSE del curso (no borradas), con resumen de casos, `ORDER BY f.name, v.version_no DESC`. |
| **Detalle** | `GET /golden-sets/{versionId}` | `get` | Detalle con casos (transcript + referenceScores). |
| **Publicar** | `POST /{versionId}/publish` | `publish` | Sólo DRAFT con **3–5 casos**; pasa a PUBLISHED, expira calibraciones de la familia y audita. |
| **Nueva versión** | `POST /{versionId}/next-version` | `createNextVersion` | Sólo a partir de una versión **publicada del curso**; crea DRAFT con `version_no = max+1`, `based_on_version_id` apuntando a la publicada y clonado de casos. |
| **Borrado lógico** | `DELETE /{versionId}` | `deleteUnusedDraft` | Soft-delete de un **DRAFT sin uso** (ver §1.5). |
| **Propuestas de actualización** | `GET /golden-set-update-proposals` | `pendingForCourse` | Lista propuestas PENDING por nueva base institucional. |

**Copia desde base — detalles de `copyPublishedPlatformVersion`:**
- Query origen exige `v.state='PUBLISHED'`, `f.scope='PLATFORM'`, `f.course_id IS NULL`; si no, `Optional.empty()` ⇒ `IllegalStateException("La versión base no existe o no está publicada")` ⇒ **409**.
- Inserta familia COURSE (`next_version=2`), versión 1 DRAFT (`based_on_version_id=base.id`) y copia
  los casos con `SELECT ... FROM golden_set_cases WHERE golden_set_version_id = base ORDER BY case_order`.
- Si el nombre de la base ya existe como familia del curso (`UNIQUE (course_id, name) WHERE scope='COURSE'`),
  el servicio captura `DuplicateKeyException` y lanza `IllegalStateException("El curso ya posee un Golden Set")` ⇒ **409**.

**Publicar — detalles de `publish`:**
- `countCases(versionId)` debe estar en **[3, 5]**; si no ⇒ `GoldenSetSizeException` ⇒ **409**.
- `findDetail` primero (existe en el curso) ⇒ si no, `ResourceNotFoundException` ⇒ **404**.
- `publishDraft` devuelve `false` si no era DRAFT del curso ⇒ `IllegalStateException` ⇒ **409**.
- Efectos colaterales: `expirations.expireByGoldenSet(version.familyId())` y auditoría
  `golden_set.published` (`resourceType="golden-set-version"`).

**Nueva versión — detalles de `createNextDraft`:**
- Sólo origen `state='PUBLISHED'` y `f.scope='COURSE'`/`course_id`; si no ⇒ `Optional.empty()` ⇒ **409**.
- `version_no = COALESCE(MAX(version_no),0)+1` de la familia; clona todos los casos preservando
  `case_order` y `review_state`.

### 1.4 Reglas de tamaño y puntajes (invariantes de dominio)

- **Máximo 5 casos** por versión (`MAX_CASES = 5`, chequeado en `addCase`).
- **Mínimo 3 / máximo 5** para publicar (`MIN_CASES_TO_PUBLISH = 3`).
- **Puntajes de referencia**: exactamente las 5 dimensiones `AUTONOMY, CLARITY, PROGRESSION,
  COMPLIANCE, EFFICIENCY`, enteros `0..100` (`validateScores`, `MAX_REFERENCE_SCORE = 100`). El CHECK
  de BD `valid_reference_scores()` valida lo mismo (acepta claves mayúscula o minúscula por
  compatibilidad histórica V1/V2).
- El autor del caso se toma del **actor autenticado** (`actor.delegatedUserId()`), no del payload:
  el campo `author` del input es `deprecated`/ignorado en el contrato, y en `addCase`/`updateCase` se
  sobreescribe con el `delegatedUserId`. Sólo si `actor == null` (uso interno) se conserva
  `input.author`.

### 1.5 Borrado lógico de borradores sin uso

`softDeleteUnusedDraft` sólo elimina si TODAS se cumplen:

- versión `state='DRAFT'`, `deleted_at IS NULL`;
- familia `scope='COURSE'`, `course_id` correcto, `deleted_at IS NULL`;
- **sin** `calibration_runs` que referencien la versión;
- **sin** `active_calibrations` (join a run);
- **sin** `challenge_calibration_assignments` (join a run);
- **sin** `pending_evaluations` (join a run).

Si no se cumple ⇒ `false` ⇒ `IllegalStateException("No se puede eliminar: el Golden Set fue
publicado, calibrado o está vinculado a un desafío, examen o intento.")` ⇒ **409**. Si se elimina,
audita `golden_set.deleted`. El borrado marca `golden_set_versions.deleted_at`, no la familia.

### 1.6 Trazabilidad y auditoría del ciclo

`AuditRepository.record(action, type, resourceId, actor, details)` inserta en `audit_events`:
`action`, `actor_service`, `actor_user_id`, `resource_type`, `resource_id`, `request_id`,
`traceparent`, `details::jsonb`. Acciones auditadas en este flujo: `golden_set.published`,
`golden_set.deleted`. `CallerIdentity` = `(serviceId, delegatedUserId, requestId, traceparent)`.

---

## 2. Casos de Golden Set

### 2.1 Estructura del payload

`GoldenSetCaseInput` (record) / schema `GoldenSetCaseInput` del OpenAPI:

| Campo | Tipo | Obligatorio | Notas |
|---|---|---|---|
| `transcript` | array `TranscriptMessage` `minItems:1` | **Sí** | BD: `jsonb` array no vacío. |
| `challengeContext` | object `{externalChallengeId, statement}` | Según OpenAPI sí | BD (tras V16) admite `NULL`; el flujo de import lo exige no vacío (§3.3). |
| `metadata` | object libre | No | Se persiste en `safe_metadata` (`'{}'` por defecto). |
| `author` | string | OpenAPI no lo exige | **Ignorado**: el servidor usa el docente autenticado (deprecated en contrato). |
| `referenceScores` | `Dimensions` (5 claves 0..100) | **Sí** | CHECK `valid_reference_scores`. |
| `scoreJustifications` | object `{dimensión: string}` | No | Se persiste en `score_justifications` (`'{}'` por defecto). |

`TranscriptMessage`: `{role ∈ {STUDENT, TUTOR}, content (minLength 1), position (≥0), occurredAt?}`.

> **Divergencia observada de roles:** el contrato y el validador de import exigen
> `STUDENT`/`TUTOR`, pero la BD **no** restringe el rol (sólo exige array no vacío) y el seed de
> workbench usa `"student"`/`"assistant"` en minúscula (`WorkbenchCalibrationSeed.caseFor`). El
> workbench debe **renderizar ambos** pero normalizar/avisar; el flujo canónico es
> `STUDENT`/`TUTOR`.

`GoldenSetCaseSummary` (respuesta de creación/edición): `{id, order, author, reviewState}`.
`reviewState ∈ {DRAFT, REVIEWED}` (default `DRAFT`).

`GoldenSetCaseDetail` (para calibrar): `{id, transcript, challengeContext, referenceScores}`.

### 2.2 Alta individual (`POST /{versionId}/cases`)

`CourseGoldenSetService.addCase`:
1. `validateScores(input.referenceScores())` ⇒ `IllegalArgumentException` (422) si falta/está fuera de 0..100.
2. `countCases(versionId) >= 5` ⇒ `GoldenSetSizeException` (409).
3. **Anonimiza** `transcript` y `metadata` con `RealCaseAnonymizer.anonymize` (ver §4.4).
4. `addDraftCase` con `WHERE v.state='DRAFT' AND f.scope='COURSE' AND f.course_id=?`; si insertó 0
   filas ⇒ `IllegalStateException` (409) "sólo puede crearse en un Golden Set borrador del curso".
5. `case_order = COALESCE(MAX(case_order)+1, 0)`.
6. Respuesta **201** con `GoldenSetCaseSummary` y header `Location`
   `/api/llm/courses/{courseId}/golden-sets/{versionId}/cases/{caseId}`.

### 2.3 Edición individual (`PATCH /{versionId}/cases/{caseId}`)

`updateCase`: valida scores, anonimiza, y `updateDraftCase` con `WHERE c.id=? AND v.id=? AND
v.state='DRAFT' AND f.course_id=?`. Si 0 filas ⇒ `IllegalStateException` (409). Respuesta **200** con
`GoldenSetCaseSummary`. **No permite editar casos de versiones publicadas** (ni versiones de otro
curso ni otro curso).

### 2.4 Lectura

- `GET /{versionId}` devuelve `GoldenSetDetail` = `{id, familyId, name, version, state,
  basedOnVersionId, cases:[{id, order, transcript, referenceScores}]}`. **No expone** por este camino
  `challengeContext`, `metadata`, `author` ni `scoreJustifications` de cada caso (ver §7).
- `GET /golden-sets` devuelve `{items:[CourseGoldenSetView]}` con `{id, familyId, name, version, state,
  basedOnVersionId, cases:[GoldenSetCaseSummary]}`.

### 2.5 Semilla de workbench

`WorkbenchCalibrationSeed` (`@Profile("workbench")`, `ApplicationRunner`, idempotente) siembra en el
curso `22222222-...`:
- rúbricas publicadas `"Exigente"`, `"Normal"`, `"Permisiva"` (creadas desde la plantilla
  `10000000-0000-0000-0000-000000000002`);
- 3 Golden Sets publicados:
  - `"Golden Set · Predominio excelente"` → perfiles `[excellent, excellent, excellent, regular, poor]`
  - `"Golden Set · Distribución equilibrada"` → `[excellent, excellent, regular, regular, poor]`
  - `"Golden Set · Predominio regular"` → `[excellent, regular, regular, regular, poor]`
- scores: `excellent=90`, `regular=60`, `poor=25`; transcript con dos turnos
  (`role:"student"` y `role:"assistant"`); `challengeContext={challenge:"Caso demo N"}`.

Esto permite al workbench listar, abrir y calibrar sin crear datos manualmente.

---

## 3. Ingesta por lote (Batch Import)

Ruta base: `/api/llm/courses/{courseId}/golden-set-imports`. Estados del lote (`import_state`):
**`DRAFT → VALIDATING → READY | FAILED → COMMITTED`**. Cada fila (`import_rows.state`) es
`VALID`/`INVALID` con `errors jsonb` array.

### 3.1 Fase 1 — Crear lote (`POST /golden-set-imports`)

- **Header obligatorio:** `Idempotency-Key: <uuid>` (`@RequestHeader("Idempotency-Key")`, no
  opcional). El body NO la incluye.
- Body `ImportRequest`: `{goldenSetVersionId: uuid, format ∈ {JSON, CSV}, rows: [GoldenSetCaseInput]}`.
- Validaciones de servicio: `format` inválido ⇒ `IllegalArgumentException("Formato de importación
  inválido")` ⇒ **422** (mapeo genérico); `rows` nulo/vacío ⇒ `IllegalArgumentException("El lote debe
  tener filas")` ⇒ **422**.
- Cada fila se **anonimiza** (`RealCaseAnonymizer.anonymize`) antes de persistir el `payload`.
- Persistencia: inserta `import_batches` sólo si `golden_set_version_id` es DRAFT del curso; inserta
  filas numeradas 1..N. Responde **201** con `ImportBatch {id, goldenSetVersionId, format, state:"DRAFT", rows:N}`.
- **Idempotencia:** la tabla tiene `UNIQUE (course_id, idempotency_key)`. Un reintento con la misma
  clave **lanza `DuplicateKeyException`** (no devuelve el lote existente) ⇒ 422. El fallback
  `existing()` sólo se activa cuando el `INSERT ... SELECT WHERE EXISTS` inserta 0 filas (versión no
  draft/otro curso). **Ver §7 — divergencia relevante para la UI.**

### 3.2 Fase 2 — Validar lote (`POST /{batchId}/validate`)

`GoldenSetImportService.validate`:
1. `beginValidation`: pasa `DRAFT|FAILED → VALIDATING`; si no ⇒ `IllegalStateException` (409).
2. Por cada fila: `mapper.readTree(payload)` y `errors(json)`.
3. `rowResult(batch, rowNumber, valid, errors)` → `VALID`/`INVALID`.
4. `finishValidation(batch, all)` → **`READY`** si todas válidas, **`FAILED`** si al menos una inválida.
5. Responde **200** `ImportBatch {id, null, null, state, 0}` (sólo id y state significativos).

**Validación por fila (`errors`) — códigos devueltos en el array `errors`:**
- `["invalid-json"]` — payload no parseable.
- `["transcript"]` — `transcript` no es array, está vacío, o algún mensaje no tiene
  `role ∈ {STUDENT,TUTOR}` o `content` en blanco.
- `["context-or-author"]` — `challengeContext` no es objeto, o `statement` en blanco, o `author` en blanco.
- `["referenceScores"]` — alguna de las 5 claves falta o no es entero 0..100.

**Revalidación:** un lote `FAILED` puede volver a `beginValidation` y corregirse.

### 3.3 Fase 3 — Corregir fila (`PATCH /{batchId}/rows/{rowNumber}`)

`GoldenSetImportService.replaceRow`:
- Anonimiza el payload y ejecuta `replaceRow` con `WHERE r.batch_id=? AND r.row_number=? AND
  b.course_id=? AND b.state IN ('DRAFT','FAILED')`; setea `state='INVALID'`, `errors='[]'`.
- Si no actualiza ⇒ `IllegalStateException("La fila no puede modificarse")` ⇒ **409**.
- **No se puede editar mientras `VALIDATING`/`READY`/`COMMITTED`.**
- Contrato declara **204**; la implementación devuelve `void` ⇒ **200** (ver §7).

### 3.4 Fase 4 — Confirmar lote (`POST /{batchId}/commit`)

`GoldenSetImportService.commit`:
1. `claimReady`: `UPDATE import_batches SET state='VALIDATING' WHERE state='READY' AND NOT EXISTS (fila
   ≠ VALID) RETURNING golden_set_version_id`. Si no ⇒ `IllegalStateException("El lote debe estar READY
   y todas sus filas deben ser válidas")` ⇒ **409**.
2. `insertCases`: inserta `import_rows` como `golden_set_cases` del destino, con
   `case_order = COALESCE(MAX+1,0)+row_number-1`, `review_state='REVIEWED'`, y mapea
   `payload->'transcript'`, `->'challengeContext'`, `->'metadata'` (o `{}`), `->>'author'`,
   `->'referenceScores'`, `->'scoreJustifications'` (o `{}`).
3. `complete`: `state='COMMITTED'`, `committed_at=now()`.
4. Responde **201**.

**Atomicidad:** el commit es transaccional (`@Transactional`); si alguna operación falla, no se
insertan casos y el lote no queda `COMMITTED`. **Sólo commitea si todas las filas son válidas.**

### 3.5 Notas de esquema (BD)

```text
import_batches(id, course_id, golden_set_version_id→golden_set_versions, format ∈{JSON,CSV},
               state import_state DEFAULT 'DRAFT', idempotency_key, created_by_user_id,
               created_at, committed_at,
               UNIQUE(course_id, idempotency_key),
               CHECK (COMMITTED ⇔ committed_at NOT NULL))
import_rows(id, batch_id→import_batches ON DELETE CASCADE, row_number>0,
            state ∈{VALID,INVALID} DEFAULT 'INVALID', payload jsonb, errors jsonb DEFAULT '[]',
            UNIQUE(batch_id,row_number))
```

### 3.6 Datos semilla / pruebas existentes

- `GoldenSetPersistenceIT.importBatchFlowFromDraftToCommittedCases` cubre: DRAFT→validate→FAILED→
  revalidar→READY→claim→insert→COMMITTED, corrección de fila, rechazo al reclamar con filas inválidas,
  y que una clave repetida lanza `DuplicateKeyException`.
- `ImportAndAdminIT.validBatchIsValidatedAndCommittedIntoTheDraft`,
  `invalidRowsBlockTheCommit`, `unsupportedFormatIsRejected` cubren los caminos feliz/negativo por HTTP.

---

## 4. Minería de interacciones reales y casos sintéticos

### 4.1 Listado de interacciones elegibles (`GET /courses/{courseId}/eligible-interactions`)

`EligibleInteractionsService.listEligible` devuelve **fixtures fijos** (no consulta la BD), dos items:

| `id` | `preview` | `externalChallengeId` | `statement` |
|---|---|---|---|
| `e1111111-1111-1111-1111-111111111111` | "Consulta de alumno sobre tope de pila: Lucas (l.gomez@…)" | `ch-pila-01` | "Pilas con arreglos" |
| `e2222222-2222-2222-2222-222222222222` | "Consulta de alumna sobre inserción en ABB: Mariana (m.rodriguez@…)" | `ch-tree-02` | "Árboles binarios de búsqueda" |

Respuesta **200** `{items:[EligibleInteraction]}`; el resumen real incluye `id`, `preview`,
`externalChallengeId`, `statement` (el contrato mínimo sólo exige `id`, con `preview` opcional).

### 4.2 Vista previa de anonimización (`POST /{interactionId}/anonymize-preview`)

- `EligibleInteractionsService.anonymizePreview`: reconstruye la interacción cruda de muestra y aplica
  `RealCaseAnonymizer.anonymize`. Sólo conoce los **dos IDs fijos**; cualquier otro ⇒ `Optional.empty()`
  ⇒ `ResponseStatusException 404 "Interacción elegible no encontrada"`.
- El crudo de muestra contiene PII deliberada para demostrar la anonimización:
  - INT_1: nombre "Lucas", email `l.gomez@alumno.frc.utn.edu.ar`, teléfono `3514829102`,
    `metadata.student_id="88321"`.
  - INT_2: nombre "Mariana", email `m.rodriguez@facultad.edu.ar`, `metadata.email`.
- Respuesta **200** con el JSON ya anonimizado (contrato lo tipa como `GoldenSetCase`).

**Flujo completo de "incorporar una interacción real":** el backend **no** expone un endpoint
"add-to-staging". El patrón previsto es: listar → `anonymize-preview` → el docente revisa → **`POST
/{versionId}/cases`** con el JSON anonimizado (que vuelve a anonimizarse de forma idempotente) o
incluir la fila en un batch de import. Esto es un punto de diseño a cubrir explícitamente en la UI.

### 4.3 Generación asíncrona de casos sintéticos (`POST /courses/{courseId}/synthetic-golden-set-cases`)

`SyntheticGoldenSetProposalService.propose(courseId, count)`:
- `count` se acota a `[1, MAX_PROPOSED_CASES=10]` (default del controller: `2` si el body es nulo o
  `count` nulo). El contrato acepta `count ∈ [1,20]`, pero por encima de 10 se recorta a 10.
- **No hay job asíncrono real ni generación por LLM**: es un **fixture provisorio** que rota 3
  plantillas (`sampleIndex = index % 3`): recursión (`ch-rec-01`), MergeSort (`ch-sort-02`), hash con
  direccionamiento abierto (`ch-hash-03`). Cada propuesta trae transcript de 3 turnos,
  `challengeContext.externalChallengeId/statement`, `author="Generador Asistido / LLM"`,
  `reviewState="DRAFT"`.
- Respuesta **202 Accepted** con `SyntheticProposalResult {id: uuid random, state:"COMPLETED",
  items:[SyntheticCaseProposal {id, transcript, challengeContext, author, reviewState}]}`.
- El contrato tipa la respuesta como `Job {id, state ∈ {QUEUED,RUNNING,COMPLETED,FAILED}}`; la
  implementación devuelve `state="COMPLETED"` **sincrónicamente**. La UI debe tolerar que hoy es
  síncrono (aunque el código HTTP sea 202).

**Camino a persistencia:** las propuestas NO se persisten automáticamente: el docente debe revisar y
enviarlas por `POST /{versionId}/cases` (manual/asistido). No existe endpoint "aceptar propuesta".

### 4.4 Motor de anonimización (`RealCaseAnonymizer` + `TranscriptSanitizer`)

- `RealCaseAnonymizer.anonymize(JsonNode)`: clona el árbol y:
  - **elimina** las claves (case-insensitive): `studentid`, `student_id`, `userid`, `user_id`,
    `attemptid`, `attempt_id`, `email`, `studentname`, `student_name`;
  - aplica recursivamente `TranscriptSanitizer.anonymize` sobre todo **valor textual**.
- `TranscriptSanitizer.anonymize(texto)` reemplaza con regex:
  - emails → `[REDACTED_EMAIL]`;
  - IDs tipo UUID → `[REDACTED_ID]`;
  - teléfonos (8–12 dígitos, opcional `+54`/`9`) → `[REDACTED_PHONE]`.
- Se aplica en: `addCase`, `updateCase`, `GoldenSetImportService.create`, `replaceRow` y en
  `anonymize-preview`. Es **idempotente** (volver a anonimizar no rompe).

### 4.5 Propuestas de actualización de Golden Set base (`GET /courses/{courseId}/golden-set-update-proposals`)

- `GoldenSetUpdateProposalController.pending` → `GoldenSetUpdateProposalService.pendingForCourse` →
  `GoldenSetUpdateProposalRepository.pendingForCourse` (sólo `state='PENDING'`,
  `ORDER BY detected_at DESC`).
- Item: `{id, courseId, courseFamilyId, baseVersionId, baseVersion, baseCaseCount, detectedAt}`
  (`baseCaseCount` = count de casos de la versión base vía LEFT JOIN + GROUP BY).
- El contrato declara la página `GoldenSetUpdateProposalPage {items}`; el controller devuelve
  `List<GoldenSetUpdateProposal>` **plano** (sin envoltorio `items`). Divergencia (§7).
- No hay endpoint para resolver/descartar propuestas en este checkout (sólo listar).

---

## 5. Especificación completa de endpoints

### 5.1 Convenciones transversales

- **Servidor / prefijo:** OpenAPI `servers: /api/llm`; la propiedad real `app.api.private-path=/api/llm`.
- **Auth:** esquema `serviceJwt` (Bearer), pero el servicio **no valida el JWT** (lo hace el Gateway).
  La identidad se resuelve de headers `X-*` (`GatewayIdentityFilter`).
- **Cabeceras de identidad relevantes:**
  - `X-Principal-Type: service` (M2M) — habilitante.
  - `X-Service-Id: admin-service` (debe coincidir con `llm.gateway.trusted-service`).
  - `X-Service-Scopes: llm.golden-set.manage` (sep. por coma/espacio) — scope requerido.
  - `X-Delegated-User: <uuid del docente>` — obligatorio para resolver `CallerIdentity`.
  - `X-Request-Id` y `traceparent` — trazabilidad (se propagan a `ProblemDetail.requestId` y auditoría).
  - `X-User-Roles` / `X-Teacher-Course-Ids` — usados por autorización M2M/roles institucionales.
  - `Idempotency-Key: <uuid>` — **sólo** requerido en `POST /golden-set-imports`.
- **Autorización de curso:** `CourseAuthorization.requireTeacher(courseId, actor)` consulta
  `CourseMembershipPort` contra `courses-service`; si no es docente activo ⇒ **403**.
- **Modo workbench:** con `llm.workbench.enabled=true` (perfil `workbench`), si no llegan headers el
  filtro asume `ROLE_WORKBENCH` + roles PROFESSOR/ADMIN/MS + scopes de golden set; se habilita CORS
  para `http://localhost:4200`, `http://192.168.0.250:4200`, `http://100.68.49.115:4200` con métodos
  `GET/POST/PATCH/DELETE/OPTIONS` y headers `Content-Type, Idempotency-Key, X-Request-Id, traceparent`.
- **Errores:** `ApiExceptionHandler` (`@RestControllerAdvice`) devuelve **RFC 7807 ProblemDetail**
  (`application/problem+json`) con `type`, `title`, `status`, `detail`, `instance` + `requestId` y,
  según el caso, `error`/`code`.

### 5.2 Mapeo de excepciones → HTTP (ProblemDetail)

| Excepción | HTTP | Propiedades extra |
|---|---|---|
| `GoldenSetSizeException` | **409** | — (detail del mensaje) |
| `IllegalStateException` | **409** (o **503** si código `CALIBRATION_DEPENDENCY_FAILURE`) | `code` (de `CalibrationProblemDetails`) |
| `IllegalArgumentException` | **422** | `code` (`GENERIC_ERROR` si no matchea `(CALIBRATION|SUBCALIBRATION)_[A-Z0-9_]+`) |
| `ResourceNotFoundException` | **404** | `error="not_found"` |
| `ResponseStatusException` | status indicado | `403→error=forbidden`, `400→error=validation_error` |
| `MethodArgumentNotValidException` | **400** | `error=validation_error` |
| `DataIntegrityViolationException` | **422** | detail específico (scores/modelo/formato) |
| `ProviderException` | 422/503 | `error`, `provider_code` |
| `GoldenSetIncompleteException` | **400** | `code=CALIBRATION_GOLDEN_SET_INCOMPLETE`, `missing_references` |

### 5.3 Golden Sets

| # | Método | Path (bajo `/api/llm`) | Body | Éxito | Errores esperables |
|---|---|---|---|---|---|
| 1 | POST | `/courses/{courseId}/golden-sets/copy-from-base/{baseVersionId}` | — | **201** `CourseGoldenSetVersion` + `Location` | 401/403; 409 (base no publicada/no existe, curso ya tiene GS) |
| 2 | GET | `/courses/{courseId}/golden-sets` | — | **200** `{items:[CourseGoldenSetView]}` | 401/403 |
| 3 | POST | `/courses/{courseId}/golden-sets` | `{name}` | **201** `CourseGoldenSetVersion` + `Location` | 401/403; 422 (name blank); 422 (nombre duplicado) |
| 4 | POST | `.../golden-sets/{versionId}/cases` | `GoldenSetCaseInput` | **201** `GoldenSetCaseSummary` + `Location` | 401/403; 409 (max 5 / no draft); 422 (scores) |
| 5 | GET | `.../golden-sets/{versionId}` | — | **200** `GoldenSetDetail` | 401/403; 404 |
| 6 | PATCH | `.../golden-sets/{versionId}/cases/{caseId}` | `GoldenSetCaseInput` | **200** `GoldenSetCaseSummary` | 401/403; 409 (no draft); 422 (scores) |
| 7 | POST | `.../golden-sets/{versionId}/publish` | — | **200** (sin body) | 401/403; 404; 409 (tamaño ≠ 3–5 o no draft) |
| 8 | POST | `.../golden-sets/{versionId}/next-version` | — | **201** `CourseGoldenSetVersion` + `Location` | 401/403; 409 (origen no publicado) |
| 9 | DELETE | `.../golden-sets/{versionId}` | — | **204** | 401/403; 409 (en uso) |

`CourseGoldenSetVersion` (record real): `{id, familyId, version, state, basedOnVersionId}`.

### 5.4 Importación por lote

| # | Método | Path | Body / Header | Éxito | Errores |
|---|---|---|---|---|---|
| 10 | POST | `/courses/{courseId}/golden-set-imports` | body `{goldenSetVersionId, format∈{JSON,CSV}, rows[]}`; **`Idempotency-Key` (uuid)** | **201** `ImportBatch` | 401/403; 422 (formato/filas); 409 (versión no draft); 422 (clave repetida) |
| 11 | POST | `/courses/{courseId}/golden-set-imports/{batchId}/validate` | — | **200** `ImportBatch` (`READY`/`FAILED`) | 401/403; 409 (estado no válido) |
| 12 | PATCH | `/courses/{courseId}/golden-set-imports/{batchId}/rows/{rowNumber}` | `GoldenSetCaseInput` (fila) | **204** según contrato / **200** real | 401/403; 409 (lote no editable) |
| 13 | POST | `/courses/{courseId}/golden-set-imports/{batchId}/commit` | — | **201** | 401/403; 409 (no READY o filas inválidas) |

### 5.5 Interacciones elegibles y sintéticos / propuestas

| # | Método | Path | Body | Éxito | Errores |
|---|---|---|---|---|---|
| 14 | GET | `/courses/{courseId}/eligible-interactions` | — | **200** `{items:[EligibleInteraction]}` | 401/403 |
| 15 | POST | `/courses/{courseId}/eligible-interactions/{interactionId}/anonymize-preview` | — | **200** JSON anonimizado | 401/403; 404 (id desconocido) |
| 16 | POST | `/courses/{courseId}/synthetic-golden-set-cases` | `{count?}` | **202** `SyntheticProposalResult` | 401/403 |
| 17 | GET | `/courses/{courseId}/golden-set-update-proposals` | — | **200** `[GoldenSetUpdateProposal]` | 401/403 |

### 5.6 Ejemplos de ProblemDetail (RFC 7807)

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "Para publicar el Golden Set necesitás entre tres y cinco casos",
  "instance": "/api/llm/courses/22222222-.../golden-sets/aaaa.../publish",
  "requestId": "req-123",
  "code": "GENERIC_ERROR"
}
```

Para 422 por scores: `detail` genérico de `DataIntegrityViolationException` o mensaje de
`IllegalArgumentException`; `code` suele ser `GENERIC_ERROR`. Para 404 de preview:
`error="not_found"`, `detail="Interacción elegible no encontrada"`.

> **Observación de calidad:** más de un error de validación de negocio se mapea a **422** (no 400)
> porque el servicio lanza `IllegalArgumentException`; y `error` no siempre se setea. La UI debe tratar
> cualquier 4xx leyendo `detail`/`code` sin depender de un único formato.

---

## 6. Requerimientos para el Frontend Workbench

El objetivo es ejercitar el 100% de la superficie anterior. Se recomienda una app Angular 21
standalone (coherente con `AGENTS.md` §4.A: `@if`/`@for`/`@switch`, signals, `inject()`, OnPush,
`templateUrl`/`styleUrl`), con un **proxy** hacia `/api/llm` y el perfil `workbench` levantado
(`scripts/up.sh workbench`, UI en `http://localhost:4200/docente`).

### 6.1 Shell y contexto

- **Barra de contexto global:** `courseId` (default seed `22222222-2222-2222-2222-222222222222`),
  `X-Request-Id` (generar uuid por request), `X-Delegated-User` (docente demo
  `11111111-1111-1111-1111-111111111111`), toggle de identidad M2M vs workbench.
- **Interceptor HTTP** que: agrega `X-Request-Id`/`traceparent`, y presenta el JSON del `ProblemDetail`
  de cualquier error 4xx/5xx en un banner con `status`, `detail`, `code`, `requestId`.
- **Generador de `Idempotency-Key`** (uuid) reutilizado entre reintentos del mismo envío, con botón
  "reintentar mismo key" y "nuevo key" (para probar el comportamiento de duplicados).

### 6.2 Vistas de Golden Set

1. **Lista de Golden Sets** (`GET`): tabla agrupable por familia con `name`, `version`, `state`,
   `basedOnVersionId`, `#cases`, y acciones (abrir, publicar, next-version, eliminar). Badge de estado
   `DRAFT/PUBLISHED/SUPERSEDED`; resaltar borradores.
2. **Crear borrador** (`POST` con `{name}`): validación cliente de nombre no vacío; mostrar 422.
3. **Copiar desde base** (`POST copy-from-base`): input de `baseVersionId`; manejar 409 "el curso ya
   posee un Golden Set" y 409 "base no publicada".
4. **Detalle de versión** (`GET /{versionId}`): cabecera con nombre/versión/estado; **tabla de casos**
   con `order`, `id`, `author`, `reviewState`. Estado vacío + CTA "agregar caso".
5. **Acciones de cabecera:** Publicar (habilitado sólo con 3–5 casos; deshabilita y explica el porqué),
   Nueva versión (sólo si PUBLISHED), Eliminar (sólo DRAFT; confirmación; mostrar 409 con motivo).
6. **Visor de transcript (chat):** burbujas alineadas por `role` (`STUDENT` izquierda / `TUTOR`
   derecha), soportando `student/assistant` (normalizar con aviso), muestra `position` y `occurredAt`.

### 6.3 Formulario de caso (scoring + metadata)

Componente reutilizable para alta (`POST`) y edición (`PATCH`):
- **Constructor de conversación:** filas ordenables con `role` (select STUDENT/TUTOR), `content`
  (textarea con validación no vacía), `position` autoasignado; alta/baja/reordenar.
- **`challengeContext`:** `externalChallengeId` + `statement`.
- **`metadata`:** editor JSON libre (con vista previa de claves PII que serán borradas).
- **Scoring:** 5 sliders/inputs numéricos 0–100 (`AUTONOMY, CLARITY, PROGRESSION, COMPLIANCE,
  EFFICIENCY`) + justificación opcional por dimensión; validación cliente de rango y completitud.
- **Feedback:** 409 "máximo 5 casos" / "no es borrador", 422 scores.
- **Nota de anonimización:** advertir que transcript/metadata con PII se limpian server-side.

### 6.4 Asistente de importación por lote (wizard 4 fases)

1. **Paso 1 Crear:** selector `goldenSetVersionId` (DRAFT), selector `format` JSON/CSV, **carga de
   archivo** (JSON array o CSV con mapeo de columnas) → construye `rows[]`; envía con `Idempotency-Key`.
2. **Paso 2 Validar:** `POST /{batchId}/validate`; tabla de filas con `rowNumber`, estado
   `VALID/INVALID` y columna de errores (`invalid-json`, `transcript`, `context-or-author`,
   `referenceScores`) **junto al campo afectado**.
3. **Paso 3 Editar filas:** `PATCH /{batchId}/rows/{rowNumber}` con el mismo formulario de caso;
   revalidar el lote tras corregir.
4. **Paso 4 Confirmar:** `POST /{batchId}/commit`; mostrar resumen (N casos, orden resultante,
   `review_state=REVIEWED`) y manejar 409 si aún hay filas inválidas.

Requisitos adicionales: soportar lotes `FAILED` y revalidación; bloqueo de edición cuando el lote no
está `DRAFT/FAILED`; vista previa completa antes del commit.

### 6.5 Minería de interacciones reales

- **Lista de elegibles** (`GET`): tarjetas con `preview`, `externalChallengeId`, `statement`.
- **Modal "previsualizar anonimización"** (`POST /anonymize-preview`): **diff lado a lado** crudo vs
  anonimizado (mostrar `[REDACTED_EMAIL]`, `[REDACTED_ID]`, `[REDACTED_PHONE]` y campos eliminados);
  botón "usar como caso" que abre el formulario de caso pre-cargado y luego `POST /{versionId}/cases`;
  manejar 404.
- Alternativa: "agregar al staging de import" construyendo una fila y usando el wizard.

### 6.6 Casos sintéticos y propuestas de actualización

- **Generador sintético:** input `count` (1–20, efectivo 1–10), `POST`; manejar 202 y estado
  `COMPLETED` sincrónico; mostrar tarjetas de propuesta con transcript + `challengeContext` y badges
  `author="Generador Asistido / LLM"`, `reviewState="DRAFT"`; botón "aceptar y guardar caso"
  (→ `POST /{versionId}/cases`) con edición previa de scores (el modelo nunca fija la referencia).
- **Bandeja de propuestas de actualización:** `GET /golden-set-update-proposals`; mostrar
  `baseVersion`, `baseCaseCount`, `detectedAt`; CTA "crear versión desde la nueva base"
  (flujo: `copy-from-base` o `next-version` + incorporar los casos que el docente seleccione).

### 6.7 Flujos de prueba obligatorios (cobertura 2xx/4xx/5xx)

- **Camino feliz completo:** crear borrador → agregar 3 casos → publicar → next-version → agregar/
  editar → importar lote válido → minar interacción → generar sintéticos.
- **Negativos de negocio:** publicar con 0/1/2 o 6 casos (409); editar caso de publicación (409);
  eliminar borrador en uso (409); agregar caso a versión publicada (409); scores fuera de rango (422);
  nombre vacío (422); copy-from-base con versión no publicada (409) y curso con GS ya copiado (409).
- **Negativos de import:** formato inválido/rows vacío (422); fila con `transcript` vacío,
  `challengeContext` sin `statement`, scores incompletos (validate→FAILED con `errors`); commit con
  filas inválidas (409); edición de fila en estado no editable (409); **replay con misma
  `Idempotency-Key`** (observar 422 hoy — documentar como hallazgo).
- **Negativos de minería:** `anonymize-preview` de id desconocido (404).
- **Red/servidor:** simular backend caído y validar que la UI muestra el banner y no congela (el seed
  y los mocks locales permiten apagarlo).
- **Autorización:** sin scope → 401; docente de otro curso (courses-mock) → 403.

### 6.8 Accesibilidad y UX

- Roles ARIA en el visor de chat (`role="log"`), `aria-live` para errores de validación, labels en
  formularios de scoring, foco gestionado en modales, deshabilitar submit mientras hay campos
  inválidos, mensajes de estado (cargando/éxito/error/vacío) en cada operación.

---

## 7. Divergencias contrato ↔ implementación y riesgos (auditoría)

> Estos puntos salen de comparar `docs/contracts/llm-service.openapi.yaml` con el código; son
> insumos para decidir si se ajusta contrato o código, no para improvisar. **No se propone ninguna
> modificación de esquema ni contrato sin aprobación** (§3 AGENTS.md).

1. **`GET /golden-sets/{versionId}`:** contrato `GoldenSetVersion` (con `cases: GoldenSetCase[]` que
   incluyen `challengeContext`, `metadata`, `author`, `reviewState`); implementación devuelve
   `GoldenSetDetail.CaseItem {id, order, transcript, referenceScores}`. **Faltan** `challengeContext`,
   `metadata`, `author`, `reviewState`, `scoreJustifications` en la respuesta de detalle.
2. **`POST /golden-sets`:** contrato `GoldenSetInput {name, copyFromBaseVersionId?}`; el controller
   `CreateGoldenSetDraft` sólo lee `name` e ignora `copyFromBaseVersionId` (la copia tiene su propia
   ruta `copy-from-base`). No rompe el caso de uso, pero el contrato sugiere un parámetro que el
   backend ignora silenciosamente.
3. **`CourseGoldenSetVersion`:** el contrato lo exige con `name` y `cases`; el record devuelto en
   create/copy/next-version **no incluye** `name` ni `cases`.
4. **`publish`:** contrato responde `200 GoldenSetVersion`; la implementación responde `200` sin body.
5. **`PATCH /golden-set-imports/{batchId}/rows/{rowNumber}`:** contrato `204`; implementación
   probablemente `200` (método `void` sin `@ResponseStatus`) — verificar en runtime.
6. **`commit`:** contrato `201 ImportBatch`; implementación `201` sin body.
7. **`Idempotency-Key`:** el contrato lo marca obligatorio en casi todas las rutas de golden sets e
   imports; **sólo** `POST /golden-set-imports` lo lee (`@RequestHeader`, requerido). El resto lo
   ignora. La idempotencia real existe únicamente en `import_batches (course_id, idempotency_key)`.
8. **Replay de import con clave repetida:** `GoldenSetImportRepository.create` delega en la constraint
   `UNIQUE(course_id, idempotency_key)`, que **lanza `DuplicateKeyException`**; el fallback
   `existing()` no cubre ese caso. Resultado: **422** en vez de devolver el lote existente (comportamiento
   confirmado por `GoldenSetPersistenceIT`). La spec funcional §8.2 promete "no duplica casos", pero la
   UX de idempotencia no está completa.
9. **`GET /golden-set-update-proposals`:** contrato `GoldenSetUpdateProposalPage {items}`;
   implementación devuelve un **array plano**.
10. **Roles de transcript:** contrato exige `STUDENT`/`TUTOR`; la BD no lo restringe y el seed usa
    `student`/`assistant`. El validador de import sí exige `STUDENT`/`TUTOR` (por eso una fila del seed
    no pasaría la importación). Inconsistencia a unificar.
11. **Estado `SUPERSEDED`:** documentado y en el enum, sin transición observada en el código de curso.
12. **Interacciones elegibles y sintéticos:** ambos son **fixtures en memoria** (IDs y textos fijos),
    sin persistencia ni LLM real; el workbench sólo podrá ver 2 interacciones y 3 plantillas.
13. **`GET /courses/{courseId}/golden-sets`** declara parámetros `page`/`size`, pero el controller
    `list` no los lee (sin paginación real).

---

## 8. Apéndice

### 8.1 Esquema de datos (V2 + V11/V12/V16)

- `golden_set_families(id, scope, course_id, name, next_version, created_by_user_id, created_at,
  deleted_at, deleted_by_user_id)`; `UNIQUE(course_id,name) WHERE scope='COURSE'`.
- `golden_set_versions(id, family_id, version_no, state, revision, based_on_version_id,
  created_by_user_id, created_at, published_at, deleted_at, deleted_by_user_id)`;
  `UNIQUE(family_id,version_no)`; trigger de inmutabilidad para publicadas.
- `golden_set_cases(id, golden_set_version_id, case_order, review_state, transcript, challenge_context,
  safe_metadata, author, reference_scores, score_justifications, created_at)`;
  `UNIQUE(golden_set_version_id, case_order)`; CHECKs de `jsonb`/`valid_reference_scores`.
- `import_batches`, `import_rows` (ver §3.5).
- `golden_set_update_proposals`, `golden_set_derivations` (V3/V51), `audit_events`.
- V10 eliminó la columna `provenance` (REAL/SYNTHETIC) — el modelo actual **no** guarda procedencia en
  el caso, aunque la spec §6 la liste; sólo el `author` distingue origen.

### 8.2 Archivos fuente clave consultados

- Contrato: `docs/contracts/llm-service.openapi.yaml` (paths 135–240; schemas 916–1090).
- Spec: `docs/03-capacidades-de-ia/golden-set-y-calibracion/02-especificacion-funcional.md`.
- Historias: `.../historias/ep-03/{h01..h05}.md` (golden set), `ep-04/h01.md` (calibración),
  `ep-06/{h01..h06}.md` (evaluación/score/auditoría).
- Servicios: `CourseGoldenSetService`, `GoldenSetImportService`, `SyntheticGoldenSetProposalService`,
  `GoldenSetDerivationService`, `GoldenSetUpdateProposalService`, `EligibleInteractionsService`,
  `RealCaseAnonymizer`, `TranscriptSanitizer`, `CalibrationExpirationService`.
- Adaptadores: `CourseGoldenSetController`, `GoldenSetImportController`,
  `SyntheticGoldenSetController`, `EligibleInteractionsController`,
  `GoldenSetUpdateProposalController`; `CourseGoldenSetRepository`, `GoldenSetImportRepository`,
  `GoldenSetUpdateProposalRepository`, `AuditRepository`.
- Seguridad: `GatewayIdentityFilter`, `GatewayIdentitySupport`, `IdentityHeaders`,
  `GoldenSetAuthorization`, `CourseAuthorization`, `WorkbenchCorsConfiguration`.
- Config/seeds: `application.yml`, `application-workbench.yml`, `WorkbenchCalibrationSeed`.
- Migraciones: `V1`, `V2`, `V8`, `V10`, `V11`, `V12`, `V16`, `V51`.
- ITs: `GoldenSetFlowIT`, `GoldenSetPersistenceIT`, `ImportAndAdminIT`.

### 8.3 Cómo levantar el entorno de workbench

```bash
./scripts/up.sh workbench      # levanta llm-service + frontend Angular + gateway-mock + courses-mock
./scripts/up.sh workbench debug # + puertos de BD/management
# abrir http://localhost:4200/docente
```
El perfil `workbench` activa `WorkbenchCalibrationSeed`, el bypass de identidad local y CORS.
