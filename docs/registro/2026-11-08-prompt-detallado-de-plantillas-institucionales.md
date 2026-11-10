# Prompt detallado aprobado de las plantillas institucionales

Fecha: 2026-11-08. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.

## Qué pasaba

El front del admin no podía precargar el prompt guardado de una plantilla de rúbrica. `GET /courses/{courseId}/rubrics/{versionId}/detailed-prompt` solo lee versiones de un curso, y las plantillas institucionales (familia `PLATFORM`, sin curso) no tenían ruta equivalente.

Además, la confirmación institucional guardaba el prompt aceptado solo en `user_prompt` y nunca en `detailed_prompt`: ninguna plantilla tenía prompt aprobado ni origen.

## Regla vigente

1. **Sin migración.** Las columnas `detailed_prompt*` de V172 viven en `rubric_version_v2` y no dependen del alcance de la familia.
2. **Lectura.** Nuevo `GET /admin/rubric-templates/{rubricVersionId}/detailed-prompt`, con un esquema propio, `RubricTemplateDetailedPrompt`. Permiso `llm.rubric-template.read` (ADMIN), como el resto de la lectura de plantillas.
   - Devuelve el prompt aprobado (`source: APPROVED`, con `origin`, `approved_by_user_id` y `approved_at`) o, si la plantilla no lo tiene, su `user_prompt` no vacío (`source: USER_PROMPT`, sin origen ni datos de aprobación: no se inventan).
   - No mira el estado de la versión: sirve en borrador, publicada o reemplazada.
   - 404 si la versión no es de una plantilla institucional vigente (de un curso, dada de baja o inexistente) o no tiene ningún prompt.
   - No se tocó `RubricVersionResponse`: lo comparten el admin, el catálogo de los cursos y las rúbricas del curso, y agregarle un campo cambiaba lo que ven los docentes. Por eso el esquema es aparte.
3. **Escritura.** La confirmación institucional guarda en el mismo `INSERT` el `user_prompt` aceptado como prompt detallado: origen `GENERATED` si es idéntico al que arma la plantilla, `EDITED` si no; aprobó el admin que confirma, a la hora del reloj del servicio. Se hace en el alta porque una versión publicada es inmutable. A mano y sin prompt no se guarda ninguno.
   - Si la plantilla no se puede armar con los datos del pedido (por ejemplo, un carácter de control en el nombre de una dimensión), el origen queda `EDITED` y la confirmación no falla.
   - `generator_version` solo informa la plantilla si el origen es `GENERATED` o si el bundle vino de un flujo asistido; un prompt manual editado queda sin versión.
4. Las plantillas anteriores no tienen prompt aprobado y se leen por su `user_prompt`. No se hizo ningún relleno retroactivo: habría que inventar origen y aprobación.
5. Mismo interruptor que la ruta del curso: `llm.evaluation.detailed-prompt.enabled`.
6. No se agregó el `PUT` análogo: el front solo necesitaba la lectura.
7. Solo el admin lee la ruta nueva. El docente ya tiene la de su curso; precargar el prompt de una plantilla al partir de ella no se pidió y quedó fuera.

## Pendiente del front

El back está completo; el front todavía no consume la ruta. Ver `TPI/HANDOFF/handoff-front-detailed-prompt-plantillas.md`: llamar a la ruta al abrir el editor, precargar según `source`, tratar el 404 como "sin prompt" y regenerar los tipos del OpenAPI. La PR 2505 del front (edición de puntajes de calibración) no lo cubre.

## Contratos

- OpenAPI 4.59.0 (aditivo), sobre la 4.58.0 de la PR 446.
- Sin AsyncAPI, migraciones ni dependencias nuevas.

## Pruebas

- `RubricTemplateDetailedPromptControllerTest` (aprobado, `user_prompt` sin aprobación y 404) y `InstitutionalDetailedPromptServiceTest`.
- `InstitutionalAuthoringServiceTest`: el prompt aceptado viaja como prompt detallado y a mano sin prompt no viaja nada.
- `InstitutionalRubricAuthoringIT` (Postgres): la confirmación guarda el prompt y el admin lo lee; una plantilla anterior responde su `user_prompt`; 404 sin prompt, de un curso o dada de baja; 403 a un docente.
- `develop-route-roles.tsv`: fila de la ruta nueva.
