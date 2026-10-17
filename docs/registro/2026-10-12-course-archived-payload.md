# `COURSE_ARCHIVED`: payload confirmado y documentación sincronizada

Fecha: 2026-10-12. Épica G03 — RAG y consulta de material (HU 3964, tarea 7613).

## Qué se hizo

Se sincronizó la documentación con el consumo **implementado** de `COURSE_ARCHIVED`: el payload
quedó confirmado con Tema 02 (adenda de Tema 02 §6.1) y el evento dejó de figurar como "propuesto"
en el AsyncAPI publicado.

## Qué decía antes / qué dice ahora

| Punto | Antes | Ahora |
|---|---|---|
| Adenda de Tema 02 §6.1 | "Propuesta de payload", **a confirmar**; "el consumidor no se implementa hasta que Tema 02 acuerde el payload" | Payload **confirmado** (2026-10-12) e implementado |
| Campos de la adenda §6.1 | `archivedAt`, `archivedBy`, `finalState` (camelCase) | `archived_at`, `archived_by`, `final_state` (snake_case, regla de plataforma) |
| `docs/contracts/llm-service.asyncapi.yaml` — `CourseArchivedEvent` | `PROPUESTO, no implementado todavía`; payload "lo define el productor" | `IMPLEMENTADO (2026-10-12)` con payload snake_case (schema explícito) |
| Operación `consumeCourseArchived` | `x-implementation-status: proposed` | `implemented` + `x-message-key: course_cohort_id` |
| Versión del AsyncAPI | `9.0.0` | `9.1.0` (cambio aditivo) |

No se cambió ningún evento, payload ni key del **contrato bilateral de ingesta de material**
(`llm-service-courses-service-material-ingestion.asyncapi.yaml`): `COURSE_ARCHIVED` no es parte de
ese contrato y se gobierna aparte. Tampoco se tocó el código del consumidor
(`CourseMaterialListener.archive`), que ya usaba los nombres snake_case correctos.

## Evidencia en el código

- Consumo y retiro: `CourseMaterialListener.archive` → `RagMaterialRetirementService.retireCourse`.
- Validación del payload: `course_cohort_id` (UUID), `archived_at` (ISO-8601 con `Z`), `final_state`
  (`ARCHIVED`/`CLOSED`) obligatorios; `archived_by` (UUID) opcional.
- Tests: `CourseMaterialListenerTest.archivesACohortAndRetiresItsMaterial`,
  `anArchivedCohortWithoutCohortIdOrFinalStateGoesToDeadLetter`.

## Pendiente

- La política de pendientes y el bloqueo del cierre con evaluaciones abiertas siguen abiertos con
  Tema 02 (adenda §9, T02-8 / B-7): la confirmación es del **payload**, no de esas reglas.
- `docs/contracts/equipos/tema-02-cursos-y-matricula.md` (§3.2 y §6, punto 2) todavía describe el
  nombre y payload de `COURSE_ARCHIVED` como "a confirmar"; conviene sincronizarlo.
