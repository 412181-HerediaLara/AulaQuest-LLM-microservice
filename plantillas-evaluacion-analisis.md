# Análisis y plan de corrección — Biblioteca de plantillas (`evaluation-presets`)

**Rama analizada:** `feature/plantillas-evaluacion-port`
**Commit de feature:** `1d55da4` (catálogo de presets de evaluación con publicación y clonado)
**Commit de estilo:** `e081f95` (fixes PMD/Checkstyle)
**Estado:** PR #17 mergeado en `develop`; el PR fue revertido por el usuario.
**Fecha del análisis:** 2026-09-27

> **Recordatorio de baseline:** en este checkout `origin/develop` seguía apuntando a `5d3d6c6`
> (con la feature mergeada) y los archivos existen en disco. Antes de tocar la migración hay que
> `git fetch` y confirmar que la reversión del PR ya está en `develop` (ver §7, decisión V43 vs V44).

---

## 1. Qué implementa la rama

"Biblioteca de plantillas" = **evaluation presets**: un catálogo comunitario de presets de
evaluación (rúbrica + golden set opcional) que un docente publica y luego clona a un curso destino.

Componentes agregados (~1070 LOC):

| Capa | Archivo |
|------|---------|
| Migración | `app/src/main/resources/db/migration/V43__evaluation_presets.sql` |
| Dominio | `EvaluationPreset`, `PresetSummary`, `PresetDetail`, `PresetPage`, `PresetVisibility` |
| DTOs | `PublishPresetRequest`, `ClonePresetRequest` |
| Repositorio | `EvaluationPresetRepository` (+ `findById` nuevo en `RubricVersionRepository`) |
| Servicios | `EvaluationPresetService`, `EvaluationPresetCloneService` |
| Controller | `EvaluationPresetController` (4 endpoints) |
| Contrato | `docs/contracts/llm-service.openapi.yaml` (+4 paths, +3 schemas) |

Endpoints:
- `GET  /api/llm/evaluation-presets`
- `GET  /api/llm/evaluation-presets/{id}`
- `POST /api/llm/evaluation-presets` (requiere `Idempotency-Key`)
- `POST /api/llm/evaluation-presets/{id}/clone-to-course/{courseId}` (requiere `Idempotency-Key`)

---

## 2. Veredicto

| Criterio | Resultado |
|----------|-----------|
| **Testing** | ❌ **Cero tests.** Hay 218 tests en el repo y ninguno menciona `EvaluationPreset` / `evaluation_presets` / `evaluation-presets`. |
| **Coverage** | ❌ No puede sostener el umbral normativo del **90%** (`app/pom.xml:121-131`, contador `INSTRUCTION`, elementos `BUNDLE` y paquete `domain`). ~1070 LOC sin cubrir. |
| **Lógica de implementación** | ❌ **No funciona en runtime.** Desalineación repo ↔ migración + uso incorrecto de primitivas de clonado. Publicar es imposible por ambos caminos. |
| **Contrato OpenAPI** | ⚠️ Se actualizó y es consistente con el controller, pero declara campos que el repo nunca persiste. |

---

## 3. Defectos encontrados (con ubicación)

### 3.1 Repositorio ↔ migración desalineados (rompe GET y POST)
1. **`author_user_id` no existe.** El `WHERE` lo usa en
   `EvaluationPresetRepository.java:58, :66, :87, :89, :108`, pero la columna real es
   `created_by_user_id` (`V43__evaluation_presets.sql:12`). → `GET /evaluation-presets` y
   `GET /evaluation-presets/{id}` fallan con error SQL (`column "author_user_id" does not exist`).
2. **Snapshots fantasma.** El `SELECT` lee `rubric_snapshot` / `golden_set_snapshot`
   (`EvaluationPresetRepository.java:106, :163-164`) que **no existen** en V43; y `save()`
   (`:119-132`) **nunca los escribe**. El snapshot que se construye en `publish()` se descarta.
   → segundo error SQL + `PresetDetail` sin snapshots.
3. **`golden_set_version_id NOT NULL`** (`V43:11`) contra un servicio que lo trata como opcional
   (`EvaluationPresetService.java:131`). Publicar sin golden set → `DataIntegrityViolationException`.
4. **`Finder` de golden set mal invocado.** `findDetail(courseId, versionId)` exige
   `scope='COURSE' and course_id=?` (`CourseGoldenSetRepository.java:216-237`), pero se le pasa
   `rubric.familyId()` (`EvaluationPresetService.java:134` y `EvaluationPresetCloneService.java:104`).
   Un UUID de familia de rúbrica nunca va a matchear un `course_id`.
   → publicar **con** golden set siempre lanza "El Golden Set origen debe estar publicado";
   el clon **descarta el golden set en silencio**.
5. **Comparación de familias inválida.** `rubric.familyId().equals(goldenSetDetail.familyId())`
   (`EvaluationPresetService.java:138`): rúbrica y golden set tienen *familias distintas*; la
   asociación correcta es por **curso**, no por familia.

**Consecuencia global:** publicar un preset falla por los dos caminos (con golden set → 422;
sin golden set → NOT NULL). El POST principal es inutilizable.

### 3.2 Modelo incoherente (publicar vs clonar)
- El `publish` valida "rúbrica publicada" sin restringir scope.
- El `clone` usa `createDraftFromPublishedTemplate` (`RubricVersionRepository.java:274-312`), que
  **exige `f.scope='PLATFORM' and f.course_id is null`**.
- El clon del golden set usa `copyPublishedPlatformVersion` (`CourseGoldenSetRepository.java:57-102`),
  que también **exige scope `PLATFORM`**.
- Es decir: se publica desde cualquier rúbrica, pero solo se puede clonar si la source era una
  plantilla institucional `PLATFORM`. Bajo el modelo pedido (source = rúbrica de curso), ambas
  primitivas dejan de servir.

### 3.3 Semántica de partición
- `EvaluationPresetService.java:179` guarda `rubric.familyId()` en la columna de partición
  `curso_cohorte_id`. Un UUID de familia de rúbrica no es un curso/cohorte. Viola el invariante de
  plataforma (`curso_cohorte_id` es la clave de partición, AGENTS §2).

### 3.4 Fuga de visibilidad
- El query expone **todo preset `visibility='COURSE'` de cualquier curso** a cualquier usuario
  (`EvaluationPresetRepository.java:58, :108`). No hay filtro por curso ni por membresía.

### 3.5 Manejo de errores
- `SnapshotSizeException` (`EvaluationPresetService.java:256`) es `RuntimeException` sin handler en
  `ApiExceptionHandler` → responde **500** en vez de 413/422.
- Contrato declara `400` para publish/clone, pero `IllegalArgumentException` responde **422**
  (`ApiExceptionHandler.java:183-186`).

### 3.6 Capas / código muerto
- `EvaluationPresetCloneService` lanza `ResponseStatusException` (tipo web) desde la capa
  `application` (`:84`) — viola hexagonal e inconsistente con `ResourceNotFoundException`.
- `ClonePresetRequest` no se usa en ningún controller (código muerto).
- El controller recibe `HttpHeaders headers` y no lo usa (`:74, :86, :102, :126`).

---

## 4. Decisiones tomadas por el usuario

1. **Persistir snapshots** de rúbrica/golden set como **jsonb** en la tabla.
2. **No agregar `cursoCohorteId` al request de publish.** El curso se **deriva de la rúbrica de
   origen** (`llm.rubric_families.course_id`) y se **exige que quien publica sea docente de ese curso**.
3. **Al final se debe ejecutar `mvn verify` y la cobertura Jacoco debe ser > 90%**.

---

## 5. Plan de implementación

### 5.1 Migración `V43__evaluation_presets.sql`
- Agregar `rubric_snapshot JSONB NOT NULL` y `golden_set_snapshot JSONB` (nullable, según contrato).
  - Opcional: `CHECK (pg_column_size(rubric_snapshot) <= 262144)` espejando el límite app de 256 KB.
- Quitar `NOT NULL` de `golden_set_version_id`.
- Mantener `created_by_user_id` (el repo debe alinearse a ella, no al revés).
- Renombrar la función trigger `update_updated_at_column()` a `evaluation_presets_touch_updated_at()`
  para no exponer un nombre genérico (hoy solo existe en V43, pero es reusable por error).
- Índices nuevos: `(created_by_user_id)` y, si se adopta §5.6, `(curso_cohorte_id, visibility)`.

### 5.2 `EvaluationPresetRepository`
- Reemplazar `author_user_id` → `created_by_user_id` en las 5 consultas.
- `save()`: persistir `rubric_snapshot`/`golden_set_snapshot` (cast `?::jsonb`) y permitir
  `golden_set_version_id` null.
- `summaryRow`/`detailRow`: null-guard antes de `UUID.fromString` en `golden_set_version_id`;
  `rubric_snapshot` no nulo; `golden_set_snapshot` puede serlo.

### 5.3 `RubricVersionRepository`
- **Nuevo** `Optional<UUID> findFamilyCourseId(UUID versionId)`: devuelve `rubric_families.course_id`
  (null si `PLATFORM`).
- **Nuevo** `createDraftFromPublishedVersion(UUID courseId, UUID versionId, String name, UUID actorId)`:
  clonado de `createDraftFromPublishedTemplate` (`:274-312`) **sin el filtro de scope** (solo
  `state='PUBLISHED'`). No tocar el método existente (lo usa el flujo institucional).

### 5.4 `CourseGoldenSetRepository`
- **Nuevo** `copyPublishedVersionToCourse(UUID courseId, UUID baseVersionId, UUID actorId)`:
  generaliza `copyPublishedPlatformVersion` (`:57-102`) quitando `f.scope='PLATFORM' and f.course_id is null`
  (deja `state='PUBLISHED'`).
- La validación del publish **no necesita método nuevo**: con el curso real,
  `findDetail(rubricCourseId, goldenSetVersionId)` funciona y garantiza mismo curso + `PUBLISHED`.

### 5.5 Servicios
**`EvaluationPresetService`**
- `publish`:
  - `rubricCourseId = rubricRepository.findFamilyCourseId(rubric.id())`; si null (source `PLATFORM`)
    → `IllegalArgumentException` (422).
  - Validar golden set con `findDetail(rubricCourseId, goldenSetVersionId)`; eliminar la comparación
    `rubric.familyId().equals(goldenSetDetail.familyId())`.
  - `cursoCohorteId = rubricCourseId`.
  - Snapshots persistidos por `save()`.
- **Nuevo** `UUID resolveSourceCourse(UUID rubricVersionId, CallerIdentity actor)`: valida publicada
  + curso presente, para autorizar **antes** de persistir.

**`EvaluationPresetCloneService`**
- Usar `createDraftFromPublishedVersion` en lugar de `createDraftFromPublishedTemplate`.
- Usar `copyPublishedVersionToCourse` en lugar de `copyPublishedPlatformVersion`.
- Sacar `ResponseStatusException`; usar `ResourceNotFoundException` (404) e `IllegalStateException` (409).
- Recomputar/copiar snapshots en el preset clonado.

**`EvaluationPresetController`**
- `publish`: `actor = authorization.require()` → `course = service.resolveSourceCourse(...)` →
  `courseAuthorization.requireTeacher(course, actor)` → `service.publish(...)`.
- `clone`: ya autoriza (`:128`).
- Quitar params `HttpHeaders headers` sin uso.
- Borrar `ClonePresetRequest` (código muerto) o wirearlo al body.

### 5.6 Visibilidad (decisión de seguridad pendiente)
Hoy se filtran presets `COURSE` de todos los cursos. Propuesta:
- Agregar query param opcional `courseId` al `GET /evaluation-presets`; con `courseId`, autorizar
  docente/miembro y filtrar por `curso_cohorte_id`; sin él, devolver `INSTITUTIONAL` + propios.
- Alternativa minimalista (sin tocar contrato): listar solo `INSTITUTIONAL` + propios (colapsa
  `COURSE` con `PRIVATE`). **Requiere confirmación** (§7).

### 5.7 Excepciones y contrato
- `ApiExceptionHandler`: `@ExceptionHandler(EvaluationPresetService.SnapshotSizeException.class)` → 413 (o 422).
- OpenAPI: `400` → `422` en publish/clone; agregar `413`; agregar `courseId` si se adopta §5.6.

---

## 6. Plan de testing (cierra el 90%)

**Unitarios (JUnit 5 + Mockito + AssertJ, estilo `CourseGoldenSetControllerTest`):**
- `EvaluationPresetControllerTest`: publish autoriza docente del curso resuelto (orden
  `require → requireTeacher → publish`); clone autoriza; 201 + `Location`; usa `Idempotency-Key`.
- `EvaluationPresetServiceTest`: publish sin/con golden set; rúbrica no publicada → IAE; golden set
  no publicado → IAE; source `PLATFORM` → IAE; snapshot > 256 KB → `SnapshotSizeException`; replay
  idempotente; `findAvailable` valida page/size y total 0; `findById` → `ResourceNotFoundException`;
  `resolveSourceCourse` null/ausente.
- `EvaluationPresetCloneServiceTest`: éxito rúbrica + golden set; sin golden set; replay; preset no
  visible → 404; rúbrica no publicada → 409.
- Records de dominio (`PresetVisibility`, `EvaluationPreset`, `PresetSummary`, `PresetDetail`,
  `PresetPage`): construir + getters (el gate exige ≥90% en el paquete `domain`).

**Integración (Testcontainers, `extends AbstractIntegrationIT`):**
- `EvaluationPresetRepositoryIT`: `save` + `findByIdAndVisible` incluyendo snapshots y
  `golden_set_version_id` null; `findAvailable` filtra institution/curso/propio + `q` + paginado.
- `EvaluationPresetFlowIT` (MockMvc E2E): seed de rúbrica + golden set publicados de un curso →
  `POST publish` 201 → `GET list` → `GET {id}` con snapshots → `POST clone-to-course` 201 (rúbrica
  draft + golden set copiado) → replay idempotente → 403 si no es docente → 404 preset inexistente →
  422 source no publicada.
- Tests de los métodos nuevos (`findFamilyCourseId`, `createDraftFromPublishedVersion`,
  `copyPublishedVersionToCourse`).

**Cobertura:** ejercitar ambas ramas de cada `if` (null golden set, replay hit/miss, etc.), porque el
gate es `INSTRUCTION COVEREDRATIO ≥ 0.90` en `BUNDLE` y en el paquete `domain`
(`app/pom.xml:106-131`).

---

## 7. Preguntas abiertas (requieren confirmación antes de ejecutar)

1. **Source = rúbrica de curso:** ¿se rechaza publicar desde una rúbrica `PLATFORM` (`course_id` null)?
   Tu instrucción lo implica, pero conviene confirmarlo porque cierra el flujo de plantillas
   institucionales.
2. **Golden set del mismo curso** que la rúbrica, cuando se provee. ¿Correcto?
3. **Visibilidad (§5.6):** ¿agrego `courseId` al `GET` (cambio de contrato) o reduzco `COURSE` a
   "solo propios"?
4. **V43 editar en sitio vs V44:** si la migración ya se aplicó en algún entorno compartido, va `V44`
   para no romper el checksum de Flyway. ¿Dónde se aplicó ya?
5. **413 vs 422** para snapshot demasiado grande.

---

## 8. Riesgos

- **Índices únicos `*_families_course_name_unique (course_id, name)`**: clonar dos presets con el
  mismo nombre (rúbrica o golden set) al mismo curso produce `DuplicateKeyException` (422). Definir
  si el nombre clonado debe sufijarse.
- **Editar `V43` tras haberse aplicado en cualquier DB rompe Flyway** (checksum). Ver §7.4.
- **Cambio de contrato** en §5.6 (agregar `courseId`) impacta consumidores del gateway; requiere
  aprobación por AGENTS §3 ("Consultar primero" ante cambios de contrato OpenAPI).
- **Idempotencia**: el hash del clon se calcula en el controller (`hash(id, courseId)`) y no incluye
  la identidad del actor; verificar que `IdempotencyRepository.replay` ya scopea por actor para no
  filtrar respuestas entre usuarios.
- **Migración `V43` editada en sitio**: si el revisor del PR de reversión aún tiene la rama, coordinar
  el rebase.

---

## 9. Verificación final (gate obligatorio)

```bash
git diff --check
./mvnw clean compile
./mvnw verify          # tests + IT + Checkstyle + PMD + jacoco check
./mvnw jacoco:report   # confirmar ≥90% (BUNDLE y domain)
```

Reportar el **% real de cobertura** y la **prueba focalizada** de cada flujo (publish/clone), no solo
"verify verde".

---

## 10. Anexo — evidencia de los hallazgos clave

- `EvaluationPresetRepository.java:58` → `where visibility = 'INSTITUTIONAL' or visibility = 'COURSE' or author_user_id = ?`
- `V43__evaluation_presets.sql:12` → `created_by_user_id UUID NOT NULL` (no existe `author_user_id`)
- `EvaluationPresetRepository.java:106` → `select ..., rubric_snapshot, golden_set_snapshot` (no existen en V43)
- `EvaluationPresetRepository.java:119-134` → `insert` sin snapshots
- `V43__evaluation_presets.sql:11` → `golden_set_version_id UUID NOT NULL`
- `EvaluationPresetService.java:134` → `goldenSetRepository.findDetail(rubric.familyId(), goldenSetVersionId)`
- `EvaluationPresetCloneService.java:104` → `goldenSetRepository.findDetail(sourceRubric.familyId(), preset.goldenSetVersionId())`
- `EvaluationPresetService.java:179` → `new EvaluationPreset(presetId, rubric.familyId(), ...)`
- `RubricVersionRepository.java:280` → `where ... f.scope = 'PLATFORM' and f.course_id is null`
- `CourseGoldenSetRepository.java:63` → `where ... f.scope = 'PLATFORM' and f.course_id is null`
- `EvaluationPresetService.java:256` → `SnapshotSizeException` sin handler en `ApiExceptionHandler`
- `git ls-files` en tests: 0 coincidencias de `Preset`.
