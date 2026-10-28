# Prompt detallado y golden set asistido del evaluador del tutor

Fecha: 2026-10-22. Todo queda detrás de `llm.evaluation.detailed-prompt.enabled`, que por defecto está en
`false`: con el flag apagado no hay rutas ni worker. Registro de la decisión:
[`2026-10-22-g03-evaluador-tutor-prompt-golden-set`](../../registro/2026-10-22-g03-evaluador-tutor-prompt-golden-set.md).

## Flujo del docente

1. **Rúbrica 1..N.** Cada dimensión tiene clave, nombre, peso, qué evalúa y anclas bajo, medio y alto, con
   nota de referencia y ejemplo opcional. Los pesos son mayores que 0 y suman 100, igual que en
   `RubricValidator.validateModularRubric`. El peso 0 sigue rechazado.
2. **Prompt detallado.** El docente escribe qué evaluar y pide
   `POST /courses/{courseId}/evaluation-prompt-drafts`. Recibe `202` con un id y consulta
   `GET .../evaluation-prompt-drafts/{id}` hasta que el estado sea `COMPLETED`. El resultado trae
   `detailed_prompt`, `warnings` (`AMBIGUITY`, `ASSUMPTION`, `WEIGHT_INCONSISTENCY` u `OTHER`),
   `generator_version` y `model_id`.
3. **Golden set asistido.** Con el enunciado y la misma rúbrica, `POST /courses/{courseId}/synthetic-golden-set-cases`
   (con `dimensions`) devuelve `202`, y `GET .../synthetic-golden-set-cases/{id}` devuelve hasta 5
   conversaciones. Las conversaciones rotan las anclas baja, media y alta. Cada una trae `suggestion` con
   `reference_scores` y `score_justifications`. La conversación y la evidencia por dimensión
   (`score_justifications`) las escribe el generador; las notas (`reference_scores`) las pone el evaluador
   del curso con el mismo contrato que la calibración (`generator_version` `golden-case-v3`), para que lo
   sugerido sea lo que el modelo puntuaría. Sin `dimensions`, la misma ruta sigue devolviendo las
   plantillas de siempre.
4. **Aprobar o editar.** El docente carga los casos que quiere con el flujo de siempre
   (`POST /courses/{courseId}/golden-sets/{versionId}/cases`), confirmando o corrigiendo las notas. Después
   aprueba el prompt en la versión de rúbrica en borrador con
   `PUT /courses/{courseId}/rubrics/{versionId}/detailed-prompt`. Si manda `source_draft_id` y el texto
   coincide exactamente con el del borrador, el origen queda `GENERATED`; en cualquier otro caso, `EDITED`.
5. **Uso.** Al publicarse la versión, el prompt aprobado queda congelado con ella (trigger
   `rubric_version_v2_immutable`). La calibración lo usa como `INSTRUCCIONES DOCENTE`. Si no hay prompt
   aprobado, usa el `user_prompt` crudo. La evaluación real de intentos suma la misma sección con el prompt
   aprobado de la versión que aplica. Sin prompt aprobado, su prompt no cambia: no usa el `user_prompt`
   ([registro](../../registro/2026-10-22-g03-evaluador-usa-prompt-detallado.md)).

## Reglas

- **El modelo solo propone.** Nada entra al golden set oficial ni se activa sin que el docente lo haga con el
  flujo existente. Ese flujo vuelve a validar y anonimizar.
- **Asíncrono por el límite del Gateway.** El API Gateway corta las llamadas a los 3 s, así que los dos
  pedidos se guardan en `evaluator_authoring_jobs` (V171) y los corre un worker con `SKIP LOCKED`. La
  entrada se borra al cerrar el trabajo y la fila se purga a los 7 días.
- **Modelo y gasto.** El modelo es el de la función `GENERATOR` (el del curso si tiene uno, si no el global)
  y pasa por el AI Gateway con la atribución del curso. Un curso sin IA se rechaza al pedir (`409`). Si el
  curso se queda sin IA o sin presupuesto mientras el trabajo corre, el trabajo falla con `AI_DISABLED` o
  `BUDGET_EXHAUSTED`.
- **Separación de instrucciones y datos.** La plantilla de sistema es fija
  (`prompts/evaluator-authoring/*-v1.txt`). El texto del docente viaja delimitado como dato. No se loguean
  prompts.
- **La salida no se repara.** Si no cumple la forma pedida (JSON, claves exactas de la rúbrica, notas
  enteras de 0 a 100), el trabajo se reintenta hasta 3 veces y después falla con `INVALID_MODEL_OUTPUT`.

## Pendiente

- **UI del docente.** Va en el repositorio del frontend, en otra rama.
- **Modelo distinto para generar y para juzgar.** Hoy el asistente usa `GENERATOR` y la calibración usa
  `EVALUATOR`. Conviene asignarles modelos de familias distintas para no inflar la coincidencia.
- **Peso 0 para dimensiones informativas.** Queda a decisión de Lucas.
