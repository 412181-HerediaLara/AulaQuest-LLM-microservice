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
     `JdbcEvaluatorTeacherPromptStore`, y solo cuando la calibración vigente se hizo con esas instrucciones (ver «Efecto en datos existentes»).
   - El flag `detailed-prompt` sigue gobernando solo el PUT/GET del prompt detallado y su asistente.
4. **Herencia del prompt.** La versión siguiente copia solo `user_prompt`. El prompt detallado aprobado no se hereda: describe las
   dimensiones de la versión anterior y, si se copiara, taparía lo que el docente edite en la nueva (la lectura es
   `coalesce(detailed_prompt, user_prompt)`). Se vuelve a generar y aprobar en la versión nueva.

## Efecto en datos existentes

- **Regla de la corrección.** El intento se corrige con las instrucciones docentes solo si la rúbrica con la que se evalúa es la de la
  calibración vigente (del desafío o del curso) y esa corrida se hizo con ellas (`calibration_runs.teacher_prompt_calibrated`, V217).
- **Calibraciones anteriores a este cambio** (marca en `false`): no vieron las instrucciones, así que siguen corrigiendo sin ellas, como
  hasta ahora, hasta que el docente las recalibre. No se invalidan ni se tocan.
- **Calibraciones nuevas o recalibradas** (marca en `true`, el valor por defecto): corrigen con el prompt de su versión de rúbrica. Una
  versión publicada es inmutable; si el docente cambia el prompt crea una versión nueva, que hereda el prompt del docente (no el detallado) y se calibra con el nuevo.
  Los desafíos asignados a la calibración vieja conservan el prompt viejo y los nuevos usan el nuevo.
- Sin calibración vigente (rúbrica institucional configurada) no se agregan instrucciones, como antes.
- El `profileHash` (`sha256(rúbrica + modelo)`) no cambia, así que no se invalida ninguna calibración activa.

## Contratos y datos

- OpenAPI 4.56.0, aditivo: `deployment_id` en `CalibrationInput` y un cuerpo opcional en `createInstitutionalCalibrationRun`.
- **V217**, aditiva: `calibration_runs.teacher_prompt_calibrated BOOLEAN NOT NULL`. Las filas existentes quedan en `false`; las corridas
  nuevas, en `true` (`DEFAULT`). Sin `UPDATE` ni borrados.
- Sin cambios en AsyncAPI ni dependencias.

## Pruebas

- `CalibrationEvaluationPromptsTest`: el prompt estándar lleva las instrucciones antes de la conversación; sin ellas queda igual.
- `RealCalibrationExecutorTest`: una corrida estándar manda las instrucciones al modelo de la corrida.
- `JdbcEvaluatorTeacherPromptStoreTest`: aplica la misma precedencia que la calibración; un prompt vacío o nulo no agrega nada.
- `CalibrationRunControllerTest` e `InstitutionalCalibrationControllerTest`:
  - el modelo elegido manda y no se llama a `select-for-calibration`;
  - un modelo que no es candidato da 422;
  - una clave repetida con otro modelo da 409.
- `EvaluationWithDetailedPromptIT` (actualizado a la regla nueva, con la calibración vigente sembrada): con la marca de V217, sin prompt
  aprobado se corrige con el del docente; con una calibración anterior (marca en `false`) no entra ninguna instrucción; sin ningún prompt, el
  prompt no cambia. Sin ejecutar: no hubo Docker ni gate en esta tanda.
