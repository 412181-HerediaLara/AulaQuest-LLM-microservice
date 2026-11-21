# Agente 3 — UI/UX y flujo de estado de la Subcalibración Jerárquica por Desafío

> **Rol:** Agente de Planificación 3 — Frontend Workbench de `llm-service`.
> **Objeto:** diseñar la **UI/UX y el flujo de estado** de la **subcalibración jerárquica por
> desafío**: selector de desafíos, precondición D-07, editor de diferencias sobre la base
> (`CourseBaseline` + `ChallengeOverlay`), cascada/rebase (D-10, D-47, D-50, D-73, D-74) y el store
> `HierarchicalCalibrationStore` con visor de perfil efectivo.
> **Rama de trabajo:** `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`.
> **Fecha:** 2026-10-04.
> **Complementa a:** `11-arquitectura-workbench-frontend-plan-sdd-agente-5.md` (arquitectura del
> Workbench, Tab 4 · Calibration Cockpit, unidad `U04.b2`) y `10-reporte-workbench-golden-sets-agente-2.md`
> (Golden Sets). **No los reemplaza:** profundiza la superficie jerárquica que ambos tratan de forma
> resumida.
> **Fuentes leídas:** `06-subcalibracion-jerarquica.md`, `07-rubrica-ponderada-y-subcriterios.md`,
> `08-maquina-de-estados-corridas-y-activaciones.md`, `09-flujos-ui-calibracion-y-gestion-skills.md`,
> `V51__hierarchical_calibration.sql`; dominio `domain/calibration/*`; servicios
> `ChallengeCalibrationService`, `CalibrationRebaseService`, `CalibrationHierarchyService`,
> `GoldenSetDerivationService`; controlador `HierarchicalCalibrationController`; puertos
> `CalibrationHierarchyPort`; tests `CalibrationHierarchyIT`,
> `CalibrationRebaseExpirationIT`, `ChallengeCalibrationServiceTest`.

## Índice

1. [Resumen ejecutivo](#1-resumen-ejecutivo)
2. [Verdad de partida: contrato, persistencia y brechas](#2-verdad-de-partida-contrato-persistencia-y-brechas)
3. [UI/UX de Subcalibración](#3-uiux-de-subcalibración)
4. [Flujo de Cascada y Rebase](#4-flujo-de-cascada-y-rebase)
5. [HierarchicalCalibrationStore](#5-hierarchicalcalibrationstore)
6. [Visor de Perfil Efectivo](#6-visor-de-perfil-efectivo)
7. [Trazabilidad de decisiones → UI](#7-trazabilidad-de-decisiones--ui)
8. [Brechas y preguntas al usuario (gates)](#8-brechas-y-preguntas-al-usuario-gates)
9. [Anexo: contrato HTTP consumido](#9-anexo-contrato-http-consumido)

---

## 1. Resumen ejecutivo

La subcalibración jerárquica es un flujo **de dos niveles** (curso → desafío) donde el docente parte
de una **base global aprobada y activa** y produce un **overlay de diferencias inmutable** por
desafío. El diseño UI/UX se apoya en tres pilares:

1. **Bloqueo por precondición (D-07):** sin calibración global aprobada/activa no hay subcalibración;
   la UI lo explica y el backend vuelve a validarlo de forma autoritativa
   (`ChallengeCalibrationService.java:42-45` lanza `CALIBRATION_PRECONDITION_REQUIRED`).
2. **Editor de diferencias de tres capas** —rúbrica, Golden Set y skills— con acciones explícitas
   (`KEEP|REMOVE|REPLACE|ADD` para skills; `INHERITED|DERIVED|REPLACED` para el Golden Set;
   pesos `0..100` con suma exacta `100` para dimensiones) y vista comparativa heredado vs. reemplazado
   (D-08, D-49, D-51, D-53, D-54, D-57, D-58, D-60, D-64, D-69..D-71).
3. **Cascada diferida + rebase con resolución explícita** (D-10, D-47, D-50, D-73, D-74, D-76, D-77):
   tareas durables de revisión, clasificación de conflictos `APPLIED|INHERITED|INVALID|CONFLICTED` y
   **bloqueo de la corrida** mientras exista un conflicto sin resolver.

El estado se concentra en un store de Signals, `HierarchicalCalibrationStore`, que compone el estado
**del overlay** (`challenge_calibration_overlays.state`: `DRAFT → REVIEW_REQUIRED → READY →
RUNNING → PASSED|FAILED`, más `CONFLICTED` como bloqueante y `CANCELLED|CANCELLED_EXPIRED` por
vencimiento) con el estado **de la corrida de subcalibración**
(`challenge_subcalibration_runs.state`: `QUEUED → RUNNING → PASSED|FAILED`, o
`CANCELLED|EXPIRED`).

> **Hallazgo central (ver §8):** la persistencia V51 y el dominio ya modelan casi todo lo que esta UI
> necesita (estados, conflictos, tareas de cascada, derivaciones de Golden Set, subcriterios), pero
> **la superficie HTTP actual del `HierarchicalCalibrationController` sólo expone 5 rutas** y no
> publica conflictos, tareas de cascada, catálogo de desafíos ni arranque de subcalibración. Este
> documento diseña la UI completa y **separa con precisión lo consumible hoy de lo que requiere
> contrato aditivo**.

---

## 2. Verdad de partida: contrato, persistencia y brechas

### 2.1 Superficie HTTP existente (jerárquica)

Base `app.api.private-path = /api/llm`; el controlador usa el path variable `{courseCohorteId}`
(la clave de partición de plataforma) y exige rol docente vía
`GoldenSetAuthorization.require()` + `CourseAuthorization.requireTeacher(...)`
(`HierarchicalCalibrationController.java:111-115`).

| # | Método | Path | Request | Respuesta | Fuente |
|---|---|---|---|---|---|
| H1 | `POST` | `/courses/{courseCohorteId}/challenge-calibrations` | `ChallengeCalibrationRequest{challengeId, baselineRunId(@NotNull), idempotencyKey}` | `200 ChallengeOverlay` | `HierarchicalCalibrationController.java:57-63` |
| H2 | `PUT` | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/draft` | `ChallengeCalibrationDraftRequest{skills[], dimensions[], goldenSetVersionId}` | `200 ChallengeOverlay` | `:70-75` |
| H3 | `POST` | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/rebase` | `RebaseRequest{baselineRunId(@NotNull), expectedRevision}` | `200 ChallengeOverlay` | `:82-88` |
| H4 | `GET` | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/reviews` | — | `200 ChallengeOverlay` | `:94-98` |
| H5 | `GET` | `/courses/{courseCohorteId}/calibrations/{runId}/metrics` | — | `CalibrationMetricsResponse{runId, metrics[]}` | `:104-109` |

Endpoints globales que la UI combina con los anteriores:

| # | Método | Path | Uso en el flujo |
|---|---|---|---|
| G1 | `GET` | `/courses/{courseId}/active-calibration` | Chequeo D-07; `404` ⇒ sin calibración activa (`CourseEvaluationStatusController.java:47-55`) |
| G2 | `POST` | `/courses/{courseId}/calibrations/{runId}/activate-preview` | Preview de migración de desafíos (`CalibrationActivationController.java:69-76`) |
| G3 | `POST` | `/courses/{courseId}/calibrations/{runId}/activate` | Activa la global y migra desafíos elegidos (`:83-96`) |
| G4 | `GET` | `/courses/{courseId}/challenge-calibration-assignments` | Asignaciones por desafío (`CourseEvaluationStatusController.java:60-65`) |
| G5 | `GET` | `/courses/{courseId}/pending-evaluations` | Diferidos pendientes |

### 2.2 DTOs y dominio reales

`ChallengeOverlay` (dominio) expone **sólo**:

```java
record ChallengeOverlay(UUID id, UUID courseId, UUID challengeId, UUID baselineId,
    String state, long revision, String goldenSetMode,
    List<CalibrationSkillOverlay> skills,          // {skillVersionId, action, replacesSkillVersionId}
    List<CalibrationDimensionOverride> dimensions) // {key, weight BigDecimal}
```

`ChallengeCalibrationDraftRequest` (entrada H2):

```java
record ChallengeCalibrationDraftRequest(List<SkillOverlayEntry> skills,
    List<DimensionOverride> dimensions, UUID goldenSetVersionId) {
  record SkillOverlayEntry(UUID skillVersionId, String action, UUID replacesSkillVersionId) {}
  record DimensionOverride(String key, BigDecimal weight) {}
}
```

Consecuencias de diseño:
- El `ChallengeOverlay` devuelto **no trae**: catálogo de recursos heredables, lista de conflictos,
  tareas de cascada, perfil efectivo resuelto ni presupuesto de contexto. La UI debe **componer
  recursos desde el estado global activo** y pedir los faltantes por contrato aditivo (§8).
- `goldenSetMode` **no viaja en el request** de H2: el servicio conserva el valor actual
  (`ChallengeCalibrationService.java:81,103`). Cambiar de `INHERITED` a `DERIVED|REPLACED` no está
  expuesto hoy (§8, G-3).

### 2.3 Enums persistidos (V51) — verdad de datos

`llm.challenge_calibration_overlays.state` (`V51__hierarchical_calibration.sql:5`):

```
DRAFT | REVIEW_REQUIRED | READY | CONFLICTED | RUNNING | PASSED | FAILED | CANCELLED | CANCELLED_EXPIRED
```

- `golden_set_mode`: `INHERITED | DERIVED | REPLACED` (`:5`).
- Acción de skill: `KEEP | REMOVE | REPLACE | ADD`; `REPLACE` exige `replaces_skill_version_id` y
  `execution_order ≥ 0` con índice único por overlay (`:7-8`).
- `llm.calibration_rebase_conflicts.classification`: `APPLIED | INHERITED | INVALID | CONFLICTED`;
  `resolution`: `KEEP_OVERRIDE | ADOPT_BASE | REMOVED` (`:15`).
- `llm.calibration_cascade_tasks.state`:
  `PENDING_GLOBAL_ACTIVATION | REVIEW_REQUIRED | READY | SKIPPED_EXPIRED | CANCELLED | COMPLETED`,
  con `reminder_due_at` / `reminder_sent_at` (`:16`).
- `llm.challenge_subcalibration_runs.state`: `QUEUED | RUNNING | PASSED | FAILED | CANCELLED | EXPIRED`,
  con `active_slot` y **una sola activa por desafío** por índice parcial (`:17-18`).
- `llm.rubric_subcriteria`: peso `0..100`, `origin ∈ {COURSE, CHALLENGE}`, `active`, `display_order`
  (`:9-10`).
- `llm.golden_set_derivations.completeness_status`: `INCOMPLETE | COMPLETE | PUBLISHED`
  (`:13`; dominio `GoldenSetDerivation.java:17`).

### 2.4 Divergencias relevantes para la UI

| ID | Divergencia | Evidencia | Tratamiento UI |
|---|---|---|---|
| D-UI-1 | `create` y `update` **escriben siempre `REVIEW_REQUIRED`**, aunque los documentos hablan de “borrador” y V51 default es `DRAFT`. | `ChallengeCalibrationService.java:16,45,58,81,103` | La UI trata “borrador editable” por `state ∈ {DRAFT, REVIEW_REQUIRED}`; no asume `DRAFT`. Ver G-4. |
| D-UI-2 | `rebase` **no calcula conflictos**: sólo cambia `baselineId`, conserva overlay y pasa a `REVIEW_REQUIRED` con `revision+1`. | `CalibrationRebaseService.java:30-42`; test `CalibrationRebaseExpirationIT.java:44-53` | Panel de conflictos queda “vacío/no disponible” hasta contrato §8 G-2. |
| D-UI-3 | `CALIBRATION_PRECONDITION_REQUIRED`, `_CHALLENGE_NOT_ELIGIBLE` (retirado 2026-10-10), `_DRAFT_EXPIRED`, `_REBASE_CONFLICT` son `IllegalStateException` ⇒ **409** con `code` y `detail` genérico. | `ApiExceptionHandler.java:239-247`; `CalibrationProblemDetails.java:5-16` | Banner mapea `code` a copy propio; nunca muestra el stacktrace. |
| D-UI-4 | `CALIBRATION_GOLDEN_SET_INCOMPLETE` ⇒ **400** con `missing_references`. | `ApiExceptionHandler.java:69-79` | Badge “faltan N referencias” con CTA a Golden Set. |
| D-UI-5 | `CALIBRATION_SUBCRITERIA_LIMIT_EXCEEDED` y validaciones `IllegalArgumentException` ⇒ **422**. | `GoldenSetDerivationService.java:44-46`; `CalibrationHierarchyIT.java:66-70` | Validación cliente previa + error de servidor como red de seguridad. |
| D-UI-6 | `CALIBRATION_DEPENDENCY_FAILURE` ⇒ **503**. | `ApiExceptionHandler.java:242-243` | Banner de fallo transitorio; no reintenta solo. |

---

## 3. UI/UX de Subcalibración

### 3.1 Entrada y separación de flujos (D-145)

El Workbench mantiene dos entradas separadas, tal como exige D-145: **Calibración global** (Tab 4,
vista de curso) y **Subcalibración de desafío** (sub-vista del mismo tab, ruta
`calibration/courses/:courseId/hierarchical`). El ingreso a subcalibración presupone un **curso
seleccionado y calibrado**, coherente con D-07.

```
Calibration Cockpit (Tab 4)
├─ Global: cursos/:courseId/runs, /active, /runs/:runId/activate
└─ Hierarchical: courses/:courseId/hierarchical
   ├─ [:challengeId]                → Editor de diferencias
   ├─ [:challengeId]/rebase         → Resolución de conflictos
   └─ [:challengeId]/effective      → Visor de Perfil Efectivo
```

### 3.2 Selector de desafíos del curso (D-46)

**Objetivo:** elegir el desafío a subcalibrar, filtrando por tipo (regular vs. `EXAM`) y mostrando
sólo los que `llm-service` ya tiene asignados en el curso (G4). **Actualizado 2026-10-10:** la elegibilidad
no se infiere del catálogo de Desafíos ni de Cursos; `llm-service` confía en el `challengeId` de la solicitud autorizada.

**Reglas de la vista:**

- Filtro visible **Todos / Regulares / Exámenes** (D-46); el tipo lo aporta el dueño del catálogo
  (`challenges-service`), no `llm-service`. El filtro es sólo cosmético y **no cambia la
  elegibilidad**.
- **Retirado (2026-10-10):** la validación contra `ChallengeCatalogPort.Challenge{courseId, challengeId, type,
  lifecycle}` y el cliente `GatewayChallengeCatalogClient` ya no forman parte del flujo. La UI no debe
  asumir que el backend revalida `lifecycle ACTIVE` ni pertenencia al curso por catálogo.
- Búsqueda por nombre/ID y badges de estado de la subcalibración vigente (`activa`, `borrador`,
  `conflicto`, `sin subcalibrar`) leídos de las asignaciones (G4) y del overlay (H4).

**Wireframe:**

```
┌─ Subcalibración por desafío ────────────────────────────────────────────────┐
│ Curso: Análisis y Diseño de Software (2222…)   [Global: PASSED ●activa]     │
│ ─────────────────────────────────────────────────────────────────────────── │
│ Buscar: [____________________]   Tipo: (•)Todos ( )Regulares ( )Exámenes     │
│ ┌────┬──────────────────────────┬────────┬────────────┬────────────────────┐ │
│ │ ○  │ Desafío                  │ Tipo   │ Subcal.    │ Estado despl.      │ │
│ ├────┼──────────────────────────┼────────┼────────────┼────────────────────┤ │
│ │ ○  │ Pilas con arreglos       │ REG    │ activa v3  │ READY              │ │
│ │ ●  │ Examen integrador        │ EXAM   │ borrador   │ REVIEW_REQUIRED    │ │
│ │ ○  │ Árboles binarios         │ REG    │ conflicto  │ CONFLICTED ⚠       │ │
│ │ ⛔ │ Tarea cerrada 2024       │ REG    │ —          │ no elegible        │ │
│ └────┴──────────────────────────┴────────┴────────────┴────────────────────┘ │
│                                        [Crear borrador]  [Abrir]             │
└─────────────────────────────────────────────────────────────────────────────┘
```

**Estados de la vista:** `loading` (skeleton), `empty` (“el curso no tiene desafíos requeridos de
calibración”), `error` (RFC 7807 en banner), `sin-precondición` (§3.3).

### 3.3 Precondición D-07 — bloqueo explicativo

El docente **sólo puede crear/activar** una subcalibración si el curso tiene una **calibración global
activa y aprobada** (D-07). La UI comprueba esto de forma **orientativa** con
`GET /courses/{courseId}/active-calibration` (G1): la respuesta sólo puede originarse en una corrida
`PASSED` (D-161 §1.2), de modo que `404` ⇒ sin global activa ⇒ bloqueo. El backend lo valida de forma
autoritativa: al crear, `findBaseline(...)` ausente ⇒ `CALIBRATION_PRECONDITION_REQUIRED` (409)
(`ChallengeCalibrationService.java:42-45`).

**Componente gate `CalibrationPreconditionGateComponent`:**

- `preconditionSatisfied = computed(() => activeCalibration.value() != null)` (el 404 se normaliza a
  `null`; `ActiveCalibration` no expone `state`, sólo `{courseId, calibrationRunId, activatedAt}`).
- Si es `false`, el contenedor de subcalibración no monta el selector: muestra un **empty-state
  explicativo**, no un simple “disabled”.

```
┌─ No podés subcalibrar todavía ──────────────────────────────────────────────┐
│ ⛔  Este curso no tiene una calibración global activa y aprobada.            │
│                                                                             │
│  Requisito (D-07): primero calibrá el curso y activá una corrida aprobada.   │
│                                                                             │
│  Estado actual:  [Calibración global:  ⚠ sin activa]                        │
│  Corridas globales:  2 (1 FAILED · 1 QUEUED)                                │
│                                                                             │
│               [Ir a Calibración global]   [Ver historial del curso]          │
└─────────────────────────────────────────────────────────────────────────────┘
```

**Defensa en profundidad:** aunque el gate habilite la vista, un `409
CALIBRATION_PRECONDITION_REQUIRED` en `[Crear borrador]` reusa el mismo empty-state y ofrece el CTA
“Ir a Calibración global”. Nunca se muestra el detalle crudo del servidor.

### 3.4 Editor de diferencias sobre la base (D-08, D-49)

Al iniciar la subcalibración, el sistema **precarga** rúbrica, Golden Set y skills de la global activa
(D-08). La vista se organiza en **dos columnas**: `Base global (heredado)` vs. `Overlay del desafío`,
con un riel de resumen de cambios y, en la parte inferior, el **Perfil Efectivo** (§6).

```
┌─ Subcalibración · Examen integrador ──────────────────────────────── [Guardar borrador]│
│ Base: Global v4 (PASSED, hash 9f3c…)   Overlay: rev 7   Estado: REVIEW_REQUIRED         │
│ ┌── Resumen de diferencias ───────────────────────────────────────────────────────────┐ │
│ │ Rúbrica: 2 pesos cambiados, 1 dimensión nueva, 3 subcriterios   ⛔ suma 96% (≠100%)   │ │
│ │ Golden Set: DERIVED (2 nuevas referencias humanas pendientes)                       │ │
│ │ Skills: 1 KEEP · 2 REMOVE · 1 REPLACE · 2 ADD                                       │ │
│ │ Presupuesto de contexto: 18.240 / 24.000 tokens · holgura 24%                        │ │
│ └─────────────────────────────────────────────────────────────────────────────────────┘ │
│  ( Rúbrica )   ( Golden Set )   ( Skills )                                              │
│  …sección activa…                                                                       │
└─────────────────────────────────────────────────────────────────────────────────────────┘
```

Pestañas del editor (control de flujo nativo `@switch`):

#### 3.4.1 Rúbrica — dimensiones, pesos y subcriterios (D-52, D-53, D-54, D-57, D-58, D-64, D-71)

- **Dimensiones heredadas** (`origin COURSE`): siempre visibles, con peso base y peso propuesto;
  se permite llevarlas a **0 %** (no eliminan del snapshot, D-54). Nunca se borran.
- **Dimensiones agregadas** (`origin CHALLENGE`, D-57): alta con `key` inmutable, nombre,
  descripción y criterios; peso `≥ 0`. Límite por política administrativa
  (`calibration_policies.max_added_dimensions`, D-58) **y** límite técnico de contexto; el mensaje
  distingue cuál se excedió.
- **Subcriterios** por dimensión (D-64): lista ponderable; los subcriterios de cada dimensión suman
  `100 %`; un subcriterio en `0 %` queda trazable; tope `max_subcriteria_per_dimension` (default 8,
  D-71).
- **Validación de suma:** `Σ dimensiones = 100 %` exacto (D-53). La UI **nunca completa porcentajes
  en forma implícita** (D-61): muestra el faltante y exige reparto explícito.
- Regla de UI segura: `0 ≤ peso ≤ 100`, enteros/decimals según contrato; negativos **prohibidos**
  (D-54), mismos límites que `Subcriterion.java:16-24`.

```
( Rúbrica )                                                                  Σ = 96 %  ⚠
┌──────────────────────────────┬────────┬──────────┬──────────────┬─────────────┐
│ Dimensión                    │ Origen │ Base %   │ Overlay %    │ Subcriterios │
├──────────────────────────────┼────────┼──────────┼──────────────┼─────────────┤
│ Autonomía                    │ COURSE │ 30       │ [ 35 ]       │ 3 (Σ100%) ▸ │
│ Claridad de prompts          │ COURSE │ 25       │ [ 25 ]       │ 2 (Σ100%) ▸ │
│ Progresión                   │ COURSE │ 20       │ [ 20 ]       │ 2 (Σ100%) ▸ │
│ Cumplimiento / anti-jailbreak│ COURSE │ 15       │ [  0 ]       │ —           │
│ Eficiencia                   │ COURSE │ 10       │ [ 10 ]       │ 1 (Σ100%) ▸ │
│ + Riesgo de fuga (nueva)     │ CHALL. │ —        │ [  6 ]       │ 1 (Σ100%) ▸ │
└──────────────────────────────┴────────┴──────────┴──────────────┴─────────────┘
  Aviso: la suma propuesta es 96 %. Ajustá 4 puntos antes de guardar/ejecutar.  [+ Agregar dimensión]
```

#### 3.4.2 Golden Set (D-60, D-69, D-70)

Tres modos, visibles como radio-cards:

| Modo | Significado | Efecto UI |
|---|---|---|
| `INHERITED` | Reutiliza tal cual el Golden Set de la base. | Muestra badge “heredado”; habilitado si el desafío **no altera** dimensiones ni subcriterios activos (D-68). |
| `DERIVED` | Copia derivada con casos/referencias existentes precompletados; el docente completa lo nuevo. | Si hay nuevas dimensiones/subcriterios, **obliga** a derivar (D-69/D-70). Nace `INCOMPLETE` y sólo puede seleccionarse al `PUBLISHED` (D-69). |
| `REPLACED` | Golden Set propio del desafío. | Selector de Golden Set publicados del curso; snapshot conservado con procedencia (D-60). |

- Si el desafío agrega subcriterios/dimensiones y el modo sigue en `INHERITED`, la UI bloquea el
  cambio a `READY` y ofrece “Crear copia derivada”.
- Estado de la derivación: `INCOMPLETE → COMPLETE → PUBLISHED`
  (`GoldenSetDerivation.java:17`). Mientras no sea `PUBLISHED`, el CTA de corrida queda bloqueado.
- Errores: `CALIBRATION_GOLDEN_SET_INCOMPLETE` (400) con `missing_references` ⇒ badge
  “Faltan N referencias humanas” + CTA a la vista de Golden Set derivado.

#### 3.4.3 Skills — acciones `KEEP | REMOVE | REPLACE | ADD` (D-51)

La lista se agrupa por **estrato y orden explícito** (las skills de curso y de desafío se componen por
capas, descartando duplicados por hash de contenido; las instrucciones de sistema/seguridad quedan por
encima). Columnas: `Origen`, `Skill (versión exacta)`, `Acción`, `Reemplaza a`, `Orden`.

```
( Skills )                                              [Cargar skill ▸]  [Reordenar]
┌────────────┬───────────────────────────┬─────────┬────────────────────┬───────┐
│ Origen     │ Skill @ versión           │ Acción  │ Reemplaza a        │ Orden │
├────────────┼───────────────────────────┼─────────┼────────────────────┼───────┤
│ COURSE     │ rúbrica-doc v5            │ KEEP ▾  │ —                  │  1    │
│ COURSE     │ anti-fuga v3              │ REMOVE ▾│ —                  │  —    │
│ COURSE     │ tono-socrático v2         │ REPLACE▾│ tono-socrático v1  │  2    │
│ CHALLENGE  │ examen-formal v1          │ ADD  ▾  │ —                  │  3    │
│ CHALLENGE  │ diagramas-uml v1          │ ADD  ▾  │ —                  │  4    │
└────────────┴───────────────────────────┴─────────┴────────────────────┴───────┘
```

Reglas duras reflejadas en UI:
- `REPLACE` **exige** `replacesSkillVersionId` distinto de la propia skill (CHECK en V51) ⇒ el select
  de “Reemplaza a” es obligatorio y filtra versiones del mismo `skillKey`.
- `REMOVE` sobre una heredada la marca como excluida sin borrarla del snapshot (D-51).
- `ADD` sólo admite skills publicadas/habilitadas; si se carga desde el flujo y supera sanitización,
  se incorpora automáticamente (D-152); si falla, no se agrega y se muestra el `ProblemDetail` seguro.
- El **orden** (`execution_order`) es un array ordenable con drag-and-drop; la UI garantiza unicidad.
- Vista previa de deduplicación: si dos skills comparten hash de contenido, se muestra “duplicada,
  se descarta por hash”.

#### 3.4.4 Presupuesto de contexto visible (D-153)

Panel en tiempo real que se recalcula al cambiar rúbrica, Golden Set o skills y estima tokens del
perfil (instrucciones fijas + rúbrica efectiva + skills + evidencia + reserva de salida). Advierte
antes de ejecutar si supera el máximo del modelo. Es **orientativo**: la validación autoritativa es
del backend/AI Gateway (D-153, D-160).

### 3.5 Validaciones y estados de UI (resumen)

| Regla | Cálculo cliente | Bloquea | Fuente |
|---|---|---|---|
| Suma de dimensiones = 100 % | `computed` | Guardar/Iniciar | D-53 |
| Pesos `0..100`, sin negativos | `computed` | Guardar | D-54, `Subcriterion` |
| Máx. dimensiones agregadas | `computed` vs. política | Agregar | D-58 |
| Máx. subcriterios/dimensión | `computed` vs. política | Agregar | D-71 |
| Subcriterios suman 100 % por dimensión | `computed` | Guardar | D-64 |
| Golden Set derivado `PUBLISHED` | estado | Iniciar | D-69/D-70 |
| Sin conflictos pendientes | `computed` | Iniciar | D-74 |
| `REPLACE` con “reemplaza a” | `computed` | Guardar | V51:7 |
| Presupuesto ≤ máximo | estimación | Advierte/Bloquea (backend) | D-153 |

---

## 4. Flujo de Cascada y Rebase

### 4.1 Cascada diferida (D-10, D-47, D-48)

Regla de negocio (no de UI): al recalibrar un curso deben recalibrarse los desafíos vinculados **no
terminados** (D-10); la creación de esas subcalibraciones es **diferida** hasta que la nueva global
**aprueba y el docente la activa** (D-47); sólo alcanza desafíos **vigentes** y el vencimiento se
verifica **fuera de `llm-service`** (D-48). La activación global genera **tareas durables de revisión
por desafío** (D-50) en `llm.calibration_cascade_tasks`.

Máquina de la tarea de cascada (persistida en V51):

```text
PENDING_GLOBAL_ACTIVATION ──(aprueba + activa global)──► REVIEW_REQUIRED ──► READY ──► COMPLETED
        │                                                     │
        └────────────── (desafío expira) ─────────────────────┴──► SKIPPED_EXPIRED
        └────────────── (cancelación externa) ───────────────────► CANCELLED
```

La UI **no** provoca la cascada: la **visualiza**. Al aprobar/activar la global, el panel de revisión
diferida aparece con una tarjeta por desafío afectado.

### 4.2 Panel de tareas durables de revisión (D-50)

`CascadeReviewPanelComponent`: lista de tareas derivadas con `reminder_due_at`/`reminder_sent_at`.
Por tarjeta: desafío, versión global originadora, estado de la tarea, vencimiento, y acciones
“Revisar borrador” / “Descartar (adoptar base)” / “Ver historial”.

```
┌─ Revisión pendiente por recalibración global (5) ──────────────────────────────┐
│ Origen: Global v5 · activada 2026-10-04 12:30 · recordatorio 72 h antes        │
│ ┌───────────────────────────────────────────────────────────────────────────┐ │
│ │ Examen integrador            state=REVIEW_REQUIRED   vence: 2026-10-11     │ │
│ │ Personalizaciones previas: 2 pesos · 1 skill REPLACE · GS DERIVED          │ │
│ │                                    [Revisar]  [Adoptar base]  [Historial]  │ │
│ ├───────────────────────────────────────────────────────────────────────────┤ │
│ │ Pilas con arreglos           state=READY              borrador completo    │ │
│ │                                    [Iniciar recalibración]  [Revisar]      │ │
│ ├───────────────────────────────────────────────────────────────────────────┤ │
│ │ Tarea cerrada 2024           state=SKIPPED_EXPIRED    (desafío expirado)   │ │
│ │                                    [Ver historial]                          │ │
│ └───────────────────────────────────────────────────────────────────────────┘ │
└────────────────────────────────────────────────────────────────────────────────┘
```

Reglas:
- Mientras una tarea está en `REVIEW_REQUIRED`, la **subcalibración previa sigue activa** y gobierna
  las evaluaciones futuras (D-50); se muestra como badge “gobernando” en la tarjeta.
- `SKIPPED_EXPIRED`/`CANCELLED` sólo informan; no ejecutan recalibración (D-77).
- Los recordatorios (`reminder_*`) se muestran como aviso ámbar, nunca bloquean.

### 4.3 Rebase de personalizaciones (D-73)

Al activarse una **nueva base global**, cada borrador derivado **intenta conservar sus
personalizaciones** sobre la nueva base y **señala conflictos** sin descartar cambios ni decidir en
silencio. El rebase compara `CourseBaseline` anterior + overlay anterior + nueva base y clasifica cada
diferencia:

| Clasificación | Significado | UI |
|---|---|---|
| `APPLIED` | La personalización se aplica sin conflicto sobre la nueva base. | Badge verde “aplicada”. |
| `INHERITED` | La propiedad no fue modificada; vuelve a heredar de la nueva base. | Badge gris “heredada de nuevo”. |
| `INVALID` | La personalización ya no es válida sobre la nueva base (dimensión/skill inexistente). | Badge ámbar “inválida”; requiere acción. |
| `CONFLICTED` | Hay contradicción que exige decisión docente. | Badge rojo “en conflicto”; **bloquea corrida**. |

`RebaseConflict` (dominio) = `{id, overlayId, key, classification, resolution?}`; resoluciones
persistidas: `KEEP_OVERRIDE | ADOPT_BASE | REMOVED` (V51:15). El rebase actual eleva `revision` y
regresa a `REVIEW_REQUIRED` (`CalibrationRebaseService.java:39-41`).

### 4.4 Panel de resolución de conflictos (D-74, D-76)

`RebaseConflictResolverComponent`: vista de comparación (dimensión/subcriterio/peso/Golden Set/skill)
con, por conflicto, las dos opciones auditables:

- **Mantener personalización** (`KEEP_OVERRIDE`): conserva el valor del overlay del desafío.
- **Adoptar la nueva base** (`ADOPT_BASE`, D-76): descarta explícitamente la personalización; **exige
  confirmación con vista de lo que se pierde**; sólo modifica el borrador actual (overlay previo,
  subcalibración activa e historial intactos).
- `REMOVED` para elementos que dejaron de existir.

```
┌─ Resolver conflictos de rebase (3 pendientes) ───────────  ⛔ Corrida bloqueada (D-74) ┐
│ Base anterior v4 ──► Base nueva v5        Borrador Examen integrador · rev 8             │
│ ┌──────────────────────────────────────────────────────────────────────────────────────┐│
│ │ [CONFLICTED] dimensión "Autonomía" · peso                                                 ││
│ │   anterior 35 %   ·   overlay 35 %   ·   nueva base 30 %                                  ││
│ │   (•) Mantener 35 % (KEEP_OVERRIDE)   ( ) Adoptar base 30 % (ADOPT_BASE)                  ││
│ ├──────────────────────────────────────────────────────────────────────────────────────┤│
│ │ [INVALID] skill "anti-fuga v3" (deshabilitada por seguridad)                              ││
│ │   (•) Quitar del overlay (REMOVED)    ( ) Reemplazar por…  [elegir]                        ││
│ ├──────────────────────────────────────────────────────────────────────────────────────┤│
│ │ [APPLIED] Golden Set DERIVED conservado   [INHERITED] Eficiencia 10 % (sin cambios)        ││
│ └──────────────────────────────────────────────────────────────────────────────────────┘│
│   Cambios que se perderán al adoptar base: se listan antes de confirmar.                  │
│                                            [Guardar resolución]  [Descartar todo → base]   │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

### 4.5 Bloqueo de corrida (D-74) y vencimiento durante revisión (D-77)

- `canStartRun` es `false` si hay **cualquier** `CONFLICTED` o `INVALID` sin resolver. El botón
  “Iniciar subcalibración” queda deshabilitado con tooltip y un banner persistente “Resolvé los
  conflictos para iniciar”; el backend no invoca al proveedor ni consume cuota.
- Con `APPLIED`/`INHERITED` únicamente, se puede iniciar.
- Si el desafío **expira durante la revisión** (D-77), el servicio dueño del vencimiento cancela:
  la UI recibe la cancelación por integración, pasa la tarea a `SKIPPED_EXPIRED` y muestra
  “Desafío expirado: la recalibración no se ejecutará”. `llm-service` conserva el borrador y el
  historial.

### 4.6 Secuencia de la cascada y rebase

```mermaid
sequenceDiagram
    participant D as Docente
    participant W as Workbench (store)
    participant H as llm-service
    participant C as challenges-service

    Note over H: Global v5 PASSED
    D->>W: Activar global v5 (G3)
    W->>H: POST /calibrations/{run}/activate
    H-->>W: ActiveCalibration
    H-->>H: crea cascade tasks (PENDING_GLOBAL_ACTIVATION → REVIEW_REQUIRED)
    W->>H: GET assignments / reviews (G4,H4)
    H-->>W: tareas + overlay derivado
    W-->>D: Panel de revisión diferida (D-50)
    alt Base global cambió para un desafío
        D->>W: Revisar borrador
        W->>H: POST /challenge-calibrations/{chal}/rebase (H3)
        H-->>W: overlay REVIEW_REQUIRED + conflictos (APPLIED/INHERITED/INVALID/CONFLICTED)
        W-->>D: Panel de conflictos (D-74)
        D->>W: Resolver (KEEP_OVERRIDE / ADOPT_BASE / REMOVED)
        W->>H: persistir resolución (contrato §8 G-2)
    end
    Note over D,W: Conflictos pendientes ⇒ corrida bloqueada (D-74)
    C-->>H: cancelación por vencimiento (D-77)
    H-->>W: tarea SKIPPED_EXPIRED
```

---

## 5. HierarchicalCalibrationStore

Store de solo lectura remota + estado de edición, sin librería externa, con **Signals** y
`computed`, expuesto a componentes `OnPush` (AGENTS.md §4.A). Vive en
`src/app/features/calibration/data-access/hierarchical-calibration.store.ts` (unidad `U04.b2` de
`11-…agente-5.md`).

### 5.1 API service (contrato primero)

```ts
// calibration/data-access/hierarchical-calibration-api.service.ts
export interface HierarchicalCalibrationApi {
  // H1
  createOverlay(courseId: string, body: ChallengeCalibrationRequest): Observable<ChallengeOverlay>;
  // H2
  saveDraft(courseId: string, challengeId: string, body: ChallengeCalibrationDraftRequest): Observable<ChallengeOverlay>;
  // H3
  rebase(courseId: string, challengeId: string, body: RebaseRequest): Observable<ChallengeOverlay>;
  // H4
  reviews(courseId: string, challengeId: string): Observable<ChallengeOverlay>;
  // H5
  metrics(courseId: string, runId: string): Observable<CalibrationMetricsResponse>;
  // G1 / G4
  activeCalibration(courseId: string): Observable<ActiveCalibration | null>;   // 404 => null
  assignments(courseId: string): Observable<AssignmentPage>;
  // §8 (pendientes de contrato aditivo)
  cascadeTasks(courseId: string): Observable<CascadeTaskPage>;
  conflicts(courseId: string, challengeId: string): Observable<RebaseConflict[]>;
  resolveConflict(courseId: string, challengeId: string, conflictId: string, body: ResolveConflictRequest): Observable<void>;
  eligibleChallenges(courseId: string, filter?: ChallengeTypeFilter): Observable<EligibleChallengePage>;
  effectiveProfile(courseId: string, challengeId: string): Observable<EffectiveProfile | null>;
  startSubcalibrationRun(courseId: string, challengeId: string, body: StartSubRunRequest, idempotencyKey: string): Observable<SubcalibrationRun>;
  subcalibrationRun(courseId: string, challengeId: string, runId: string): Observable<SubcalibrationRun>;
}
```

Los tipos espejan los DTO Java (`ChallengeOverlay`, `CalibrationSkillOverlay`,
`CalibrationDimensionOverride`, `RebaseConflict`) en camelCase.

### 5.2 Modelo de estado (Signals)

```ts
export type OverlayState =
  | 'DRAFT' | 'REVIEW_REQUIRED' | 'READY' | 'CONFLICTED'
  | 'RUNNING' | 'PASSED' | 'FAILED' | 'CANCELLED' | 'CANCELLED_EXPIRED';

export type GoldenSetMode = 'INHERITED' | 'DERIVED' | 'REPLACED';
export type SkillAction = 'KEEP' | 'REMOVE' | 'REPLACE' | 'ADD';
export type ConflictClass = 'APPLIED' | 'INHERITED' | 'INVALID' | 'CONFLICTED';
export type ConflictResolution = 'KEEP_OVERRIDE' | 'ADOPT_BASE' | 'REMOVED';
export type CascadeTaskState =
  | 'PENDING_GLOBAL_ACTIVATION' | 'REVIEW_REQUIRED' | 'READY'
  | 'SKIPPED_EXPIRED' | 'CANCELLED' | 'COMPLETED';

export interface DimensionRow {
  key: string;
  origin: 'COURSE' | 'CHALLENGE';
  baseWeight: number;
  overrideWeight: number;          // 0..100, sin negativos (D-54)
  subcriteria: SubcriterionRow[];  // Σ = 100 por dimensión (D-64)
  changed: boolean;
}

export interface SkillRow {
  skillVersionId: string;
  skillKey: string;
  versionLabel: string;
  origin: 'COURSE' | 'CHALLENGE';
  action: SkillAction;
  replacesSkillVersionId: string | null;
  executionOrder: number;
}

@Injectable({ providedIn: 'root' })
export class HierarchicalCalibrationStore {
  private readonly api = inject(HierarchicalCalibrationApiService);
  private readonly ctx = inject(WorkbenchContextStore);

  // --- contexto ---
  readonly courseId = computed(() => this.ctx.courseId());
  readonly challengeId = signal<string | null>(null);          // selección de la ruta

  // --- recursos remotos (lectura) ---
  readonly activeCalibration = httpResource<ActiveCalibration | null>(
    () => `${this.courseId()}/active-calibration`, { defaultValue: null }); // 404 => null (G1)
  readonly eligibleChallenges = signal<EligibleChallenge[]>([]);
  readonly cascadeTasks = signal<CascadeTask[]>([]);
  readonly conflicts = signal<RebaseConflict[]>([]);
  readonly metrics = signal<CalibrationMetric[]>([]);

  // --- overlay en edición (fuente de verdad del formulario) ---
  readonly overlay = signal<ChallengeOverlay | null>(null);
  readonly revision = computed(() => this.overlay()?.revision ?? 0);
  readonly baselineId = computed(() => this.overlay()?.baselineId ?? null);
  readonly state = signal<OverlayState>('DRAFT');              // estado del overlay

  // --- borrador editable (deriva del overlay; se resetea al cambiar de desafío) ---
  readonly dimensions = linkedSignal(() => this.overlay()?.dimensions ?? []);
  readonly skills = linkedSignal(() => this.overlay()?.skills ?? []);
  readonly goldenSetMode = linkedSignal<GoldenSetMode>(
    () => (this.overlay()?.goldenSetMode as GoldenSetMode) ?? 'INHERITED');

  // --- corrida de subcalibración ---
  readonly subRun = signal<SubcalibrationRun | null>(null);    // QUEUED..PASSED|FAILED

  // --- estado de UI ---
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly problem = signal<ProblemDetail | null>(null);

  // ================== DERIVADOS (computed) ==================
  // 404 => null; 200 implica una activación originada en una corrida PASSED (D-161 §1.2)
  readonly preconditionSatisfied = computed(() => this.activeCalibration.value() != null);

  readonly weightSum = computed(() =>
    this.dimensions().reduce((sum, d) => sum + Number(d.overrideWeight), 0));
  readonly weightsValid = computed(() => Math.abs(this.weightSum() - 100) < 1e-9);

  readonly subcriteriaValid = computed(() =>
    this.dimensions().every(d =>
      Math.abs(d.subcriteria.reduce((s, c) => s + Number(c.weight), 0) - 100) < 1e-9));

  readonly addedDimensions = computed(() =>
    this.dimensions().filter(d => d.origin === 'CHALLENGE').length);

  readonly unresolvedConflicts = computed(() =>
    this.conflicts().filter(c => c.classification === 'CONFLICTED' || c.classification === 'INVALID')
      .filter(c => c.resolution == null));

  readonly canStartRun = computed(() =>
    this.preconditionSatisfied()
    && this.weightsValid() && this.subcriteriaValid()
    && this.unresolvedConflicts().length === 0
    && this.goldenSetReady()
    && (this.state() === 'READY' || this.state() === 'REVIEW_REQUIRED'));

  readonly isEditable = computed(() => this.state() === 'DRAFT' || this.state() === 'REVIEW_REQUIRED');

  readonly goldenSetReady = computed(() => {
    const m = this.goldenSetMode();
    if (m === 'INHERITED') return !this.hasNewCriteria();      // D-68
    if (m === 'DERIVED') return this.derivation()?.status === 'PUBLISHED';
    return true;                                                // REPLACED: GS elegido
  });

  readonly hasNewCriteria = computed(() =>
    this.addedDimensions() > 0 || this.hasActiveNewSubcriteria());

  readonly skillSummary = computed(() => ({
    keep: this.skills().filter(s => s.action === 'KEEP').length,
    remove: this.skills().filter(s => s.action === 'REMOVE').length,
    replace: this.skills().filter(s => s.action === 'REPLACE').length,
    add: this.skills().filter(s => s.action === 'ADD').length,
  }));

  readonly contextBudget = signal<ContextBudgetEstimate | null>(null);
}
```

**Notas de diseño:**
- `activeCalibration` usa `httpResource` y trata `404` como `null` (misma robustez que exige
  `11-…agente-5.md` AC-17 / hallazgo F1 de `evaluator-shell`).
- `linkedSignal` para que el borrador se re-hidrate cuando llega un overlay nuevo o cambia el
  `challengeId`, sin perder el trabajo si el usuario navega y vuelve (persistido server-side como
  borrador, D-147).
- El estado del overlay y el de la corrida viven separados (D-161): `state` gobierna la edición;
  `subRun.state` gobierna el polling.

### 5.3 Máquina de estados del overlay

Estados pedidos y su semántica en UI:

| Estado | Editable | Corrida habilitada | Significado | Transición a |
|---|---|---|---|---|
| `DRAFT` | Sí | No (falta revisión) | Borrador inicial/precario. | `REVIEW_REQUIRED`, `CONFLICTED`, `CANCELLED_EXPIRED` |
| `REVIEW_REQUIRED` | Sí | Sí (si completo) | Pendiente de revisión docente (precarga D-08, borrador D-50, salida de rebase). | `READY`, `CONFLICTED` |
| `READY` | Sí (con aviso) | Sí | Recursos completos, sin conflictos. | `RUNNING`, `CONFLICTED` |
| `CONFLICTED` | Sí (sólo resolución) | **No** | Conflictos de rebase sin resolver (D-74). | `REVIEW_REQUIRED` (al resolver) |
| `RUNNING` | No | — | Subcalibración en ejecución; **sin cancelación manual** (D-155). | `PASSED`, `FAILED` |
| `PASSED` | No | — | Terminal; candidata a activar como subcalibración vigente. | — |
| `FAILED` | No | No | Terminal; causa controlada; **sin reintento automático** (D-156). | — |
| `CANCELLED` / `CANCELLED_EXPIRED` | No | No | Desafío expirado/cancelado durante revisión (D-77). | — |

> **Divergencia a resolver (G-4):** hoy el backend escribe `REVIEW_REQUIRED` al crear/actualizar
> (`ChallengeCalibrationService.java:45,58,81,103`), por lo que `DRAFT` rara vez se observa. La UI no
> depende de `DRAFT` para habilitar edición.

```mermaid
stateDiagram-v2
    [*] --> DRAFT: crear overlay (H1)
    DRAFT --> REVIEW_REQUIRED: cargar/editar recursos
    REVIEW_REQUIRED --> READY: validaciones OK + GS listo
    READY --> CONFLICTED: nueva base global ⇒ rebase con conflictos
    REVIEW_REQUIRED --> CONFLICTED: rebase con conflictos
    CONFLICTED --> REVIEW_REQUIRED: resolver conflictos (D-74/D-76)
    READY --> RUNNING: iniciar subcalibración
    RUNNING --> PASSED: MAE_final ≤ 5 y max_error ≤ 10
    RUNNING --> FAILED: fuera de tolerancia / proveedor / seguridad
    DRAFT --> CANCELLED_EXPIRED: desafío expira (D-77)
    REVIEW_REQUIRED --> CANCELLED_EXPIRED: desafío expira (D-77)
    PASSED --> [*]
    FAILED --> [*]
    CANCELLED_EXPIRED --> [*]
```

La máquina de `challenge_subcalibration_runs` (agregado separado) es:
`QUEUED → RUNNING → PASSED | FAILED`, con `CANCELLED | EXPIRED` sólo por sustitución/vencimiento;
sólo una activa por desafío (índice parcial `challenge_subcalibration_one_active_uq`, V51:18).

### 5.4 Comandos

| Comando | Endpoint | Precondición cliente | Efecto en estado |
|---|---|---|---|
| `selectChallenge(id)` | — | — | set `challengeId`, resetea borrador, dispara `loadDraft()` |
| `loadDraft()` | H4 | — | hidrata `overlay`, `state`, `goldenSetMode`; `notFound` ⇒ `DRAFT` vacío |
| `checkPrecondition()` | G1 | — | set `activeCalibration`; `404/≠PASSED` ⇒ `preconditionSatisfied=false` |
| `createDraft(req)` | H1 | `preconditionSatisfied` | crea overlay; `409 _PRECONDITION_REQUIRED` ⇒ gate explicativo |
| `saveDraft()` | H2 | `weightsValid && subcriteriaValid` | sube `skills`/`dimensions`; `revision` sube; queda `REVIEW_REQUIRED` |
| `setGoldenSetMode(mode)` | H2/§8 | si `DERIVED` ⇒ deriva (D-69/70) | cambia `goldenSetMode` (hoy no expuesto, G-3) |
| `applySkill(action,...)` | H2 | `REPLACE` ⇒ reemplazo obligatorio | muta `skills`, reordena |
| `rebase(newBaselineId)` | H3 | `revision === overlay.revision` | sube `revision`, `REVIEW_REQUIRED`, carga conflictos |
| `resolveConflict(id, resolution)` | §8 | — | fija `resolution`; al quedar 0 conflictos ⇒ `REVIEW_REQUIRED` |
| `adoptBase()` | §8 (D-76) | confirmación | descarta overlay y adopta nueva base; overlay/historial previos intactos |
| `startRun(idempotencyKey)` | §8 | `canStartRun` | crea subrun `QUEUED`; inicia polling |
| `pollRun(runId)` | §8 | — | hasta `PASSED|FAILED`; **sin cancelar**, **sin reintento** |
| `loadEffectiveProfile()` | §8 | — | hidrata perfil efectivo (§6) |
| `loadMetrics(runId)` | H5 | run terminal | hidrata métricas por dimensión/subcriterio |

### 5.5 Effects

- **Autosave con debounce** (D-147): cambios de `dimensions`/`skills` disparan `saveDraft()` tras un
  debounce; cancelable. Nunca invoca proveedor ni altera la calibración activa.
- **Carga al cambiar de contexto:** `effect(() => { if (courseId()) loadCascadeTasks(); })` y
  `effect(() => { const id = challengeId(); if (id) loadDraft(); })`.
- **Polling de corrida:** `pollRun()` con `timer(0, 1500).pipe(switchMap(...), takeWhile(!terminal))`;
  se detiene en `PASSED|FAILED`.
- **Presupuesto de contexto:** recálculo ante cambios de rúbrica/GS/skills (D-153), con la misma
  función que alimenta `contextBudget`.
- **Problema → banner:** el `problemDetailInterceptor` de `U00.b` alimenta `problem`; el store sólo
  asigna `problem` en `catchError`, sin inventar copy.

### 5.6 Pruebas focalizadas previstas (unidad `U04.b2`)

| Spec | Cubre |
|---|---|
| `hierarchical-calibration.store.spec.ts` | `preconditionSatisfied`, `weightsValid`, `unresolvedConflicts`, `canStartRun`, `skillSummary` |
| `challenge-selector.component.spec.ts` | filtro regular/EXAM, elegibilidad, estados vacío/error |
| `calibration-precondition-gate.component.spec.ts` | bloqueo explicativo D-07 + `409 PRECONDITION_REQUIRED` |
| `overlay-diff-editor.component.spec.ts` | pesos `0..100`, suma 100, dimensiones CHALLENGE, acciones de skill |
| `golden-set-mode.component.spec.ts` | INHERITED/DERIVED/REPLACED, `hasNewCriteria`, derivado no `PUBLISHED` bloquea |
| `rebase-conflict-resolver.component.spec.ts` | clasificaciones, `KEEP_OVERRIDE`/`ADOPT_BASE`/`REMOVED`, bloqueo de corrida |
| `cascade-review-panel.component.spec.ts` | tareas durables, recordatorios, `SKIPPED_EXPIRED` (D-77) |
| `effective-profile.component.spec.ts` | composición de capas, hash, presupuesto |
| `hierarchical-calibration.i18n.spec.ts` | copy de `ProblemDetail` por `code` sin fuga |

---

## 6. Visor de Perfil Efectivo

El **Perfil Efectivo** (`EffectiveEvaluationProfile`) es el resultado determinista de resolver
`CourseBaseline` + `ChallengeOverlay` antes de invocar al proveedor, con hash, versiones y orden de
skills auditables (D-49 §6.2; `EffectiveEvaluationProfile.java`).

El visor `EffectiveProfileComponent` muestra **tres columnas**: `Base global`, `Overlay del desafío`,
`Perfil efectivo resuelto`, más una franja de auditoría:

```
┌─ Perfil Efectivo · Examen integrador ─────────────────────── profileHash: 4a7e… ─────────┐
│ ┌── Base global v4 ──────────┐ ┌── Overlay desafío rev 8 ──┐ ┌── Efectivo resuelto ──────┐│
│ │ Autonomía 30 %             │ │ Autonomía → 35 %          │ │ Autonomía 35 % (COURSE)   ││
│ │ Claridad 25 %              │ │ Riesgo fuga +6 %          │ │ Claridad 25 % (COURSE)    ││
│ │ Progresión 20 %            │ │ Cumplimiento → 0 %        │ │ Progresión 20 % (COURSE)  ││
│ │ Cumplimiento 15 %          │ │ skills: REPLACE/ADD       │ │ Cumplimiento 0 % (COURSE) ││
│ │ Eficiencia 10 %            │ │ GS: DERIVED (COMPLETE)    │ │ Riesgo fuga 6 % (CHALL.)  ││
│ └────────────────────────────┘ └───────────────────────────┘ │ Σ 100 % ✓  (5 dim)        ││
│                                                               │ GS efectivo: DERIVED v51b ││
│                                                               │ Skills: orden 1..4        ││
│                                                               │ Presupuesto: 18.240/24.000 ││
│                                                               └───────────────────────────┘│
│ Auditoría: baselineId 1c2f… · profileHash 4a7e… · revision 8 · reglas de precedencia (D-160)│
└────────────────────────────────────────────────────────────────────────────────────────────┘
```

Reglas del visor:
- **Rúbrica:** las dimensiones globales conservan dimensiones/pesos canónicos como marco; la rúbrica
  del desafío aporta criterios y redistribuye pesos; **el LLM nunca decide qué regla prevalece**
  (D-49, D-160). El visor es de solo lectura.
- **Golden Set:** se resuelve **uno solo** (nunca se envían ambos completos, D-49): `INHERITED`,
  `DERIVED` (referencia la versión derivada publicada) o `REPLACED`; se muestra la versión y su
  procedencia.
- **Skills:** orden explícito; se muestran duplicados descartados por hash de contenido y las
  instrucciones de sistema/seguridad “por encima” de ambas capas.
- **Presupuesto de contexto:** total y por componente; si excede el máximo, el visor explica qué
  componente reducir/reemplazar (D-49, D-153).
- El `profileHash` es el ancla de trazabilidad para auditoría y comparación histórica.

---

## 7. Trazabilidad de decisiones → UI

| Decisión | Elemento de UI / store |
|---|---|
| D-07 | `CalibrationPreconditionGateComponent`, `preconditionSatisfied`, `409 _PRECONDITION_REQUIRED` |
| D-08 | Precarga de recursos + editor de diferencias base vs. overlay |
| D-09 | Badge de subcalibración activa por desafío; “Reactivar histórica” en historial |
| D-10 | Panel de cascada (alcance por desafíos no terminados) |
| D-11 | Etiquetas de “corte por intento” y fecha de efectividad |
| D-46 | Filtro regular/EXAM del selector |
| D-47 | Tareas en `PENDING_GLOBAL_ACTIVATION` hasta activar la global |
| D-48 | Tareas `SKIPPED_EXPIRED` para desafíos no vigentes |
| D-49 | Visor de Perfil Efectivo (3 capas + hash + presupuesto) |
| D-50 | `CascadeReviewPanelComponent`; subcalibración previa “gobernando” |
| D-51 | Editor de skills `KEEP|REMOVE|REPLACE|ADD` + orden + dedupe por hash |
| D-52 | Rúbrica específica versionada por desafío |
| D-53 | Columna “Base %” vs. “Overlay %”, validación suma 100 |
| D-54 | Permite 0 %, prohíbe negativos, conserva dimensión a 0 % |
| D-55 | Sin criterios no desactivables; la rúbrica del desafío manda |
| D-57 | Alta de dimensión `origin CHALLENGE` |
| D-58 | Límite `max_added_dimensions` con mensaje diferenciado |
| D-60 | Radio-cards INHERITED/DERIVED/REPLACED; historial de procedencia |
| D-61 | Redistribución explícita; nunca auto-completar pesos |
| D-64 | Lista de subcriterios ponderables por dimensión |
| D-66 | Vista de aprobación con desglose por dimensión/subcriterio |
| D-67 | Reporte explicable (caso, referencia, desvío, umbral, config) |
| D-68 | `goldenSetReady` exige referencia por subcriterio activo |
| D-69 | Golden Set derivado `INCOMPLETE → COMPLETE → PUBLISHED` |
| D-70 | Derivación al agregar dimensión; espacio obligatorio de referencias |
| D-71 | Tope `max_subcriteria_per_dimension` |
| D-73 | Panel de conflictos con clasificaciones y comparación |
| D-74 | `canStartRun=false`; banner “corrida bloqueada” |
| D-76 | `adoptBase()` con confirmación de pérdida |
| D-77 | `SKIPPED_EXPIRED` / `CANCELLED_EXPIRED` |
| D-153 | Panel de presupuesto de contexto en tiempo real |
| D-155 / D-156 | Sin botón “Cancelar”; sin reintento automático; causa visible |
| D-161 | Separación overlay vs. subrun; revisión optimista por `revision` |

---

## 8. Brechas y preguntas al usuario (gates)

La UI descrita es construible **hoy** sólo parcialmente. Se separan las brechas:

**Consumible hoy (sin cambio de backend):**

- Precondición D-07 vía `GET active-calibration` (G1).
- Crear overlay (H1), guardar draft (H2), rebase (H3), leer reviews (H4), métricas (H5).
- Asignaciones y diferidos (G4/G5).

**Requiere contrato aditivo (bloquea partes de la UI):**

| Gate | Falta | Impacto |
|---|---|---|
| **G-1 Catálogo/elegibles** | **Retirado 2026-10-10.** No hay catálogo de desafíos en `llm-service` ni consumo de `challenges-service`/Cursos para elegibilidad. | El selector D-46 filtra sólo por asignaciones propias (G4). Filtro regular/EXAM sólo si el tipo llega en la asignación; no inferirlo del catálogo. |
| **G-2 Conflictos y cascada** | No hay endpoint que liste/resuelva `calibration_rebase_conflicts` ni que lea `calibration_cascade_tasks`. `GET reviews` devuelve sólo `ChallengeOverlay`. `rebase` no calcula conflictos. | Panel de conflictos y panel de cascada quedan sin datos. **Bloqueante de D-74.** |
| **G-3 Golden Set mode** | El request H2 no acepta `goldenSetMode`; el servicio lo lee del overlay actual. No hay ruta para “derivar” Golden Set por desafío. | No se puede pasar a `DERIVED/REPLACED` desde UI. |
| **G-4 Estado de borrador** | El backend escribe siempre `REVIEW_REQUIRED`; V51 default `DRAFT`. | Definir semántica `DRAFT` vs `REVIEW_REQUIRED` y si el borrador privado (D-148) usa `DRAFT`. |
| **G-5 Arranque de subcalibración** | No hay endpoint expuesto para `challenge_subcalibration_runs` (arrancar/poll/activar). | El CTA “Iniciar subcalibración” no tiene destino. |
| **G-6 Concurrencia (D-137/138)** | `update` (H2) no compara `revision`; `rebase` sí (`expectedRevision`). No hay `If-Match` en H2. | Riesgo de pisar ediciones concurrentes; falta control optimista uniforme. |
| **G-7 Idempotencia (D-161 §2)** | `ChallengeCalibrationRequest.idempotencyKey` existe pero el controlador lo ignora y no exige `Idempotency-Key`. | Reintentos de create podrían duplicar overlays. |
| **G-8 Dimensiones extra / subcriterios** | `DimensionOverride` sólo tiene `{key, weight}`; no modela alta de dimensión `CHALLENGE` ni subcriterios en el request. | Alta de dimensiones (D-57) y subcriterios (D-64) requieren contrato. |
| **G-9 Perfil efectivo jerárquico** | Sólo existe `effective` para `rubric-overlay` (`ChallengeRubricOverlayController`), no para el overlay de calibración. | El visor §6 necesita contrato de lectura. |

**Preguntas concretas al usuario:**

1. ¿Se prioriza el **contrato aditivo** (G-1..G-9) como unidad propia antes de `U04.b2`, o el Workbench
   consume sólo lo existente y muestra el resto como “no disponible” con estado explicativo?
2. Para D-74, ¿el bloqueo de corrida vive en la UI (gate) hasta que exista el endpoint de conflictos,
   asumiendo `CONFLICTED` en `state` como única señal?
3. ¿El estado “borrador editable” es `DRAFT` o `REVIEW_REQUIRED`? (G-4).
4. ~~¿La lista de desafíos elegibles llega desde `challenges-service` o `llm-service` expone una proyección?~~
   **Resuelto 2026-10-10:** se retiró la consulta al catálogo; la lista sale de las asignaciones que `llm-service` ya conoce.

---

## 9. Anexo: contrato HTTP consumido

Base `/api/llm`. `IK` = `Idempotency-Key` requerido; `IM` = `If-Match`; `*` = propuesto (no existe).

| Método | Path | Request | Respuesta | Estado |
|---|---|---|---|---|
| `POST` | `/courses/{courseCohorteId}/challenge-calibrations` | `ChallengeCalibrationRequest` | `ChallengeOverlay` | existe (H1) |
| `PUT` | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/draft` | `ChallengeCalibrationDraftRequest` | `ChallengeOverlay` | existe (H2) |
| `POST` | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/rebase` | `RebaseRequest` | `ChallengeOverlay` | existe (H3) |
| `GET` | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/reviews` | — | `ChallengeOverlay` | existe (H4) |
| `GET` | `/courses/{courseCohorteId}/calibrations/{runId}/metrics` | — | `CalibrationMetricsResponse` | existe (H5) |
| `GET` | `/courses/{courseId}/active-calibration` | — | `ActiveCalibration` / 404 | existe (G1) |
| `POST` | `/courses/{courseId}/calibrations/{runId}/activate-preview` | — | `ActivationPreview` | existe (G2) |
| `POST` | `/courses/{courseId}/calibrations/{runId}/activate` | `ActivationInput` | `ActiveCalibration` | existe (G3) |
| `GET` | `/courses/{courseId}/challenge-calibration-assignments` | — | `AssignmentPage` | existe (G4) |
| `GET` | `/courses/{courseId}/pending-evaluations` | — | `PendingEvaluationPage` | existe (G5) |
| `GET`* | `/courses/{courseId}/challenge-calibrations/cascade-tasks` | — | `CascadeTaskPage` | **propuesto** |
| `GET`* | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/conflicts` | — | `RebaseConflict[]` | **propuesto** |
| `POST`* | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/conflicts/{conflictId}/resolution` | `{resolution}` | `204` | **propuesto** |
| `GET`* | `/courses/{courseId}/subcalibration-eligible-challenges` | `?type` | `EligibleChallengePage` | **propuesto** |
| `GET`* | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/effective` | — | `EffectiveProfile` | **propuesto** |
| `POST`* | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/runs` + IK | `StartSubRunRequest` | `202 SubcalibrationRun` | **propuesto** |
| `GET`* | `/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/runs/{runId}` | — | `SubcalibrationRun` | **propuesto** |

**Códigos de error mapeados (ya vigentes):** `CALIBRATION_PRECONDITION_REQUIRED`,
`CALIBRATION_CHALLENGE_NOT_ELIGIBLE` (**retirado 2026-10-10**: ya no se emite; no mapear a copy de UI), `CALIBRATION_DRAFT_EXPIRED`, `CALIBRATION_REBASE_CONFLICT`,
`CALIBRATION_BASELINE_NOT_FOUND` ⇒ `409`; `CALIBRATION_GOLDEN_SET_INCOMPLETE` ⇒ `400` con
`missing_references`; `CALIBRATION_SUBCRITERIA_LIMIT_EXCEEDED`, `CALIBRATION_PROFILE_INVALID` ⇒
`422`; `CALIBRATION_DEPENDENCY_FAILURE` ⇒ `503`. La UI mapea `code` → copy propio y nunca muestra
stacktraces.
