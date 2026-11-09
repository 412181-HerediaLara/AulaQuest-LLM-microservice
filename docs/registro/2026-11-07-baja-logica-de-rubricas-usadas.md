# Dar de baja rúbricas ya usadas, con sus casos de prueba

Fecha: 2026-11-07. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/calibracion-modelo-y-prompt-docente` (misma PR que la elección de modelo).

## Qué pasaba

Ni docentes ni administradores podían sacar de la pantalla de calibración una rúbrica ya publicada.

- `DELETE /courses/{courseId}/rubric-packs/{versionId}` solo daba de baja borradores sin usos y respondía 409 a cualquier pack publicado, calibrado o con evaluaciones. Las rúbricas que se usan de verdad son publicadas y casi siempre tienen casos propios.
- Las plantillas institucionales no tenían DELETE.

## Regla vigente

1. **Baja lógica, no borrado.** Se marca la familia con `rubric_families.deleted_at` y `deleted_by_user_id`, columnas que existen desde V115. Las versiones son inmutables por trigger y no se tocan, igual que las corridas, las evaluaciones publicadas y sus FK.
2. **Pack del curso.**
   - Se da de baja aunque esté publicado o calibrado.
   - Responde 409 `LLM_RESOURCE_IN_USE` si alguna versión tiene una corrida `QUEUED` o `RUNNING`, si es la calibración activa del curso (`active_calibrations`) o si está asignada a un desafío (`challenge_calibration_assignments`).
3. **Casos de prueba del pack.**
   - Se dan de baja los golden sets del curso preparados para alguna versión de la familia (`prepared_for_rubric_version_id`, la misma relación que usa el front para listarlos).
   - No se dan de baja los que también están preparados para otra rúbrica vigente ni los que tienen una corrida en uso.
4. **Plantilla institucional.** Nuevo `DELETE /admin/rubric-templates/{rubricVersionId}`, solo para ADMIN. Responde 409 si es la rúbrica del perfil institucional o si tiene una corrida en uso.
5. **Listados.**
   - Los packs dados de baja ya no se listaban.
   - Las plantillas dadas de baja ahora tampoco se listan: `listTemplates` filtra `deleted_at`, en `GET /admin/rubric-templates` y en `GET /rubric-templates`.
   - Lanzar un pack dado de baja falla, porque `createStability` ya exigía `deleted_at is null`.

6. **Nombre libre al dar de baja (V215).** El índice único de nombre de los golden sets del curso (V2) también contaba los dados de baja, así que no se podía crear una rúbrica nueva con el nombre de una dada de baja: el golden set chocaba contra un nombre que ya no se ve. Para las rúbricas, V115 ya lo había resuelto. V215 deja el índice como `golden_set_families_course_name_active_unique` (`WHERE scope = 'COURSE' AND deleted_at IS NULL`), con el mismo criterio que la validación de la aplicación, que ya ignoraba los dados de baja. No borra ni modifica filas.

## Contratos

- OpenAPI 4.57.0.
- El DELETE de packs acepta lo que antes rechazaba: un pedido que antes daba 409 ahora da 204.
- El DELETE de plantillas es nuevo.
- Migración V215 (solo el índice). Sin cambios de AsyncAPI ni dependencias.

## Pruebas

- `RubricVersionRepositoryCoverageTest`:
  - la baja del pack ya no exige borrador sin usos y bloquea solo por corrida en uso;
  - da de baja los casos preparados solo para él;
  - si el pack está en uso, no toca los casos;
  - la plantilla se bloquea por el perfil institucional.
- `CourseRubricPackServiceTest` y `RubricTemplateServiceCoverageTest`: 204 o 409 `LLM_RESOURCE_IN_USE`.
- `AdminControllersCoverageTest`: el DELETE de plantillas responde 204.
- `PersonRoutePermissionsTest`: la ruta nueva figura en la matriz de roles, solo para ADMIN.
- **Sin IT con Postgres:** Docker no estaba disponible. Las consultas SQL nuevas solo se verificaron con mocks.
