# El evaluador de producción usa el prompt detallado aprobado por el docente

Fecha: 2026-10-22. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/evaluador-usa-prompt-detallado`.

## Decisión anterior

El prompt detallado que aprueba el docente (`rubric_version_v2.detailed_prompt`, V172) solo lo usaba la
calibración, como `INSTRUCCIONES DOCENTE` en `CalibrationEvaluationPrompts.promptModular`. La evaluación real
de intentos (`AttemptEvaluationService`) armaba el prompt de sistema solo con criterio, anclas, pesos y skills.

## Motivo

- Lo que aprobaba el docente no cambiaba la nota del alumno.
- La calibración medía un prompt distinto del que corre en producción.

## Regla vigente

1. **Mismo prompt en producción y en calibración.** Con `llm.evaluation.detailed-prompt.enabled=true`, la
   evaluación lee el `detailed_prompt` de la versión de rúbrica que realmente aplica: la configurada o la de la
   calibración vigente. Lo agrega como sección `INSTRUCCIONES DOCENTE:`, el mismo encabezado que usa la
   calibración, después de la rúbrica y antes de las skills y del formato de salida.
2. **Sin prompt aprobado, el prompt no cambia.** Queda igual byte a byte.
   - No se usa `coalesce(detailed_prompt, user_prompt)`: producción nunca incluyó el `user_prompt`, y sumarlo
     cambiaría el prompt de las rúbricas que ya tienen uno.
   - Con el flag apagado no existe el bean del puerto, así que no se consulta la tabla.
3. **Puerto de solo lectura.** `ApprovedEvaluatorPromptPort` lo implementa `JdbcRubricDetailedPromptStore`
   (`@DetailedPromptEnabled`). `AttemptEvaluationServiceConfig` lo inyecta en `PromptSources` con
   `ObjectProvider`.
4. **Reproducibilidad.** El prompt con la sección del docente es el que se envía al modelo y el que se guarda en
   `effective_prompt`, y su SHA-256 va en `prompt_version`. El prompt aprobado es inmutable, porque el trigger
   `rubric_version_v2_immutable` protege la versión publicada. Para cambiarlo hace falta otra versión, y eso
   cambia el `rubric_version_id`.
5. **Fugas.** El prompt aprobado entra a la lista del control de fugas (`EvaluatorOutputGuard`), igual que
   criterios, anclas y skills. Una justificación que copia 40 caracteres seguidos o más se rechaza y el intento
   se difiere con `INVALID_MODEL_RESPONSE`.
6. **Falla de lectura.** Si no se puede leer el prompt aprobado, el intento se difiere con `RUBRIC_UNAVAILABLE` y no
   se invoca al modelo. Así nunca se evalúa con un prompt distinto del aprobado.

Sin migración, sin cambios en OpenAPI ni AsyncAPI, y sin dependencias nuevas.

## Fuera de alcance

- **Enunciado del desafío:** hoy el contexto del evaluador es `{}`, porque `challenge_id` no viaja en
  `ATTEMPT_CLOSED`. Depende de Tema 05.
- **Encender en el servidor** `detailed-prompt.enabled`, `rubric-from-calibration.enabled` y
  `modular-rubrics.enabled`: lo hace Lucas después del merge.
- **Rúbricas de N dimensiones** distintas de las 5 institucionales: falta la conformidad de Tema 05.

## Evidencia

- Unitarios: `AttemptEvaluationTeacherPromptTest`.
  - Con prompt aprobado, la sección delimitada se envía y se persiste, con su hash.
  - Sin prompt, el prompt es idéntico al de hoy.
  - Con el flag apagado no hay puerto y no se lee nada.
  - También cubre el orden de las secciones, la fuga y la falla de lectura.
- IT con Postgres real: `EvaluationWithDetailedPromptIT`.
  - Aprueba el prompt por `PUT`, publica la versión, evalúa con el modelo fake y verifica `effective_prompt` y
    `prompt_version`.
  - Sin prompt aprobado, el `user_prompt` crudo no entra.
- Gate: ver la descripción del PR.

## Documentos relacionados

- [2026-10-22-g03-evaluador-tutor-prompt-golden-set](2026-10-22-g03-evaluador-tutor-prompt-golden-set.md)
- [14-prompt-detallado-y-golden-set-asistido](../03-capacidades-de-ia/golden-set-y-calibracion/14-prompt-detallado-y-golden-set-asistido.md)
