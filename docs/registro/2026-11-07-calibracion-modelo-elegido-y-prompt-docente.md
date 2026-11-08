# Calibrar con el modelo elegido y con las mismas instrucciones docentes con que se corrige

Fecha: 2026-11-07. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/calibracion-modelo-y-prompt-docente` (desde `develop`, con la PR #432 ya integrada).

## Qué pasaba

1. **El modelo elegido no llegaba al lanzamiento.**
   - `POST /courses/{courseId}/calibrations` no aceptaba modelo. El servidor usaba el evaluador del curso y, si no había, el destino global.
   - `POST /admin/institutional-calibration/runs` no tenía cuerpo. Para calibrar con otro modelo, el front del admin primero llamaba a
     `select-for-calibration`, que cambia el destino global de **todos** los cursos. Si el lanzamiento fallaba después, el cambio quedaba hecho.
   - La PR #432 ya aceptaba `deployment_id` en las confirmaciones, pero no al lanzar.
2. **La calibración y la corrección no usaban las mismas instrucciones docentes.**
   - La calibración leía `coalesce(detailed_prompt, user_prompt)`, pero solo lo mandaba al modelo en rúbricas modulares. La estándar
     (`DEFAULT_INSTITUTIONAL`) lo ignoraba.
   - La corrección del intento solo leía `detailed_prompt`, y solo con `llm.evaluation.detailed-prompt.enabled` prendido (apagado por defecto).
   - Resultado: se corregía con instrucciones distintas de las que se habían calibrado.
3. **La versión siguiente perdía el prompt.**
   - `createNextDraft`, `createNextCoursePack` y `createNextChallengeDraft` creaban la versión nueva con `user_prompt = ''` y sin
     `detailed_prompt`.

## Regla vigente

1. **Modelo elegido al lanzar.**
   - `deployment_id` es opcional en el cuerpo de los dos lanzamientos.
   - Tiene que ser un candidato vigente (`ProviderCredentialRepository.deployments()`); si no, responde 422 `VALIDATION_INVALID_VALUE` en
     `deployment_id`.
   - Si viene, manda sobre el evaluador del curso y sobre el destino global, y no cambia ninguno de los dos.
   - Si no viene, rige lo de siempre.
1. bis. **Modelo por defecto: el que muestra "Modelos LLM".** Rige cuando no se elige un modelo en el lanzamiento, en las confirmaciones (rúbrica y casos), en la nota sugerida de los casos propuestos y en `GET calibration-models` (`CalibrationModelDefault`).
   - Curso: primero el evaluador propio del curso (el que el docente eligió en su pestaña, aunque siga pendiente), después el **evaluador en uso** de la plataforma, siempre que sea un candidato de calibración (el asignado en `function_model_config` sin lugar de candidato no cuenta) y, solo si no hay ninguno, el candidato.
   - Antes, sin evaluador propio, el curso caía directo al candidato del admin, un modelo que todavía no había pasado la calibración.
   - Plataforma: el candidato que el admin acaba de elegir y, si no hay, el evaluador en uso.
   - Las subcalibraciones por desafío siguen usando el evaluador del curso o el candidato; no se cambiaron.
2. **Clave repetida con otro modelo.** Devuelve 409 `LLM_IDEMPOTENCY_KEY_REUSED`, igual que en las confirmaciones de #432. La corrida
   existente no se toca.
3. **Instrucciones docentes.**
   - La calibración estándar agrega la sección `INSTRUCCIONES DOCENTE:` como la modular. Sin instrucciones, el prompt queda idéntico al de
     antes.
   - La corrección lee lo mismo que la calibración, el prompt detallado aprobado o, si no hay, el del docente, con el adaptador siempre activo
     `JdbcEvaluatorTeacherPromptStore`.
   - El flag `detailed-prompt` sigue gobernando solo el PUT/GET del prompt detallado y su asistente.
4. **Herencia del prompt.** La versión siguiente copia `user_prompt` y el prompt detallado aprobado, con su origen y su aprobación, desde la
   versión publicada.

## Efecto en datos existentes

- Una rúbrica ya publicada que tenga prompt del docente se corrige con él desde que se despliegue este cambio.
- Si es estándar y se calibró antes, esa calibración se hizo sin el prompt: conviene recalibrarla.
- Las calibraciones activas siguen vigentes: el `profileHash` de la calibración es `sha256(rúbrica + modelo)` y **no incluye el prompt**, por lo que no se invalidan solas. Esos cursos pasan a corregirse con instrucciones que la calibración no vio; la decisión es **no invalidarlas automáticamente** (no hay `UPDATE` ni migración) y recalibrar las estándar con prompt docente. Incluir el prompt en el hash invalidaría de golpe todas las calibraciones activas y queda como decisión del equipo.
- No hay migración ni `UPDATE`.

## Contratos

- OpenAPI 4.56.0, aditivo: `deployment_id` en `CalibrationInput` y un cuerpo opcional en `createInstitutionalCalibrationRun`.
- Sin cambios en AsyncAPI, migraciones ni dependencias.

## Pruebas

- `CalibrationEvaluationPromptsTest`: el prompt estándar lleva las instrucciones antes de la conversación; sin ellas queda igual.
- `RealCalibrationExecutorTest`: una corrida estándar manda las instrucciones al modelo de la corrida.
- `JdbcEvaluatorTeacherPromptStoreTest`: aplica la misma precedencia que la calibración; un prompt vacío o nulo no agrega nada.
- `CalibrationRunControllerTest` e `InstitutionalCalibrationControllerTest`:
  - el modelo elegido manda y no se llama a `select-for-calibration`;
  - un modelo que no es candidato da 422;
  - una clave repetida con otro modelo da 409.
- `EvaluationWithDetailedPromptIT` (actualizado a la regla nueva): sin prompt aprobado se corrige con el del docente; sin ninguno, el prompt
  no cambia.
