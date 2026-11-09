# Modelos del curso para calibrar y métricas caso por caso de la corrida institucional

Fecha: 2026-11-09. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/calibracion-modelos-curso-y-metricas-institucionales` (desde `develop`, con la PR #446 ya integrada).

## Qué pasaba

1. **El docente veía «no hay modelo para calibrar» con un modelo asignado.**
   - `GET /courses/{courseId}/calibration-models` listaba en `items` solo los candidatos globales.
   - El modelo asignado al curso como evaluador venía únicamente en `default_deployment_id`.
   - Un modelo asignado que no es candidato global tampoco se aceptaba como `deployment_id`: respondía 422 `VALIDATION_INVALID_VALUE`.
2. **El admin no podía mostrar la tabla caso por caso de una corrida institucional.** Solo existía el error promedio por dimensión.

## Regla vigente

1. **`items` del listado de modelos**, en este orden y sin repetidos (si un id aparece dos veces queda el de mayor prioridad):
   1. `COURSE_ASSIGNED`: el modelo asignado al curso con función `evaluator`, activo o pendiente de calibración
      (`CourseModelAssignmentPort.find` devuelve ambos estados), aunque no sea candidato.
   2. `PLATFORM_ACTIVE`: el evaluador en uso de la plataforma.
   3. `CANDIDATE`: los candidatos vigentes.
   - `candidate_slot` es null si el modelo no es candidato. `default_deployment_id` no cambia.
2. **Validación de `deployment_id`.** Los tres flujos del curso (`/courses/{courseId}/calibrations`,
   `rubric-authoring/confirmations`, `rubric-packs/{id}/golden-set-confirmations`) aceptan cualquier id de ese mismo listado
   (`CalibrationModelChoicesService.choices(courseId)`). Un id ajeno sigue dando 422. El lanzamiento institucional no cambia:
   sigue exigiendo un candidato.
3. **`GET /admin/institutional-calibration/runs/{runId}/metrics`.** Mismo esquema que las métricas de un curso y mismos permisos
   que el detalle de la corrida. Lee `calibration_case_results` (que las corridas institucionales ya guardan) y el límite de PAR-14 de plataforma.
   Una corrida inexistente o que no es institucional responde 404.

## Decisiones

- **Sin migración.** Las notas por caso y dimensión de las corridas institucionales ya están en `calibration_case_results`; no hizo falta tocar la base.
- El puerto `CalibrationDraftRunPort` suma `deployment(id)` para leer proveedor y modelo de uno que no es candidato.
- Contrato: `llm-service.openapi.yaml` 4.60.0, solo aditivo.
