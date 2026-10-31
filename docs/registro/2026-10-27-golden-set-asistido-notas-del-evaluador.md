# Golden set asistido — las notas sugeridas las pone el evaluador

Fecha: 2026-10-27. Épica «G03 — Evaluador». Complementa
[`2026-10-22-g03-evaluador-tutor-prompt-golden-set.md`](2026-10-22-g03-evaluador-tutor-prompt-golden-set.md).

## Problema observado

La rúbrica y el golden set asistido llegaban presetados, pero el mismo modelo no pasaba la calibración
(MAE ≤ 5 y error individual ≤ 10). Causa: `reference_scores` los escribía el generador en la misma llamada
que inventaba la conversación, con otro prompt, para un nivel (LOW/MEDIUM/HIGH) ya fijado. La
calibración, en cambio, puntúa esa conversación con el evaluador. Las dos notas no tenían por qué
coincidir, ni siquiera con el mismo modelo.

## Qué cambia

- `GoldenSetProposalTask` ya no pide notas al generador (`golden-case-system-v3.txt`, versión
  `golden-case-v3`): escribe la conversación y, por dimensión, la evidencia que la justifica.
- `ProposedCaseScorer` puntúa cada conversación con el evaluador del curso, por el AI Gateway
  (`ModelInvocationService.invokeEvaluator`), con la rúbrica en el formato de la calibración, el hash de
  perfil y el parser WP10-B (`CalibrationEvaluationPrompts`, que expone `modularInstructions`). Esas notas son los
  `reference_scores` propuestos. El docente puede editarlas al cargar los casos.
- Si el evaluador no responde con el contrato, el trabajo reintenta o falla como
  `INVALID_MODEL_OUTPUT`; nunca se vuelve a las notas del generador.
- `EvaluatorCandidateService` lista los modelos con los que el curso puede reintentar la calibración del
  Evaluador (chat, proveedor instalado, key global o del curso), con su asignación vigente y el último
  resultado de calibración de cada uno (`CalibrationRunHistoryPort.lastResultsByDeployment`, solo lectura).

## Qué no cambia

- Sin migraciones ni cambios de contrato OpenAPI/AsyncAPI: la forma de la respuesta de la propuesta es la
  misma; solo cambia el origen de las notas. El listado de candidatos todavía no tiene endpoint.
- Rige el evaluador que atiende hoy al curso: con un modelo nuevo pendiente de calibración rige el
  anterior (`FunctionModelConfigRepository.courseConfig`). Las notas son, entonces, lo que decidiría el
  evaluador vigente, no necesariamente el candidato.

## Verificación

- `GoldenSetProposalTaskTest`, `ProposedCaseScorerTest` y `EvaluatorCandidateServiceTest`.
- Pendiente: medir con un modelo real cuánto se acerca la calibración a los umbrales con casos
  propuestos; las pruebas locales no lo certifican.
