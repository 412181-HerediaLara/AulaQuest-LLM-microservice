# Evaluador del tutor: prompt detallado, golden set asistido, PRACTICAL_GRADER y núcleo de inferencia

Fecha: 2026-10-22. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/evaluador-tutor-prompt-golden-set`. Plan de origen:
`TPI/CALIBRACION/PLAN-IMPLEMENTACION-SIN-ESPERAR-A-PRACTICAL.md`, que reúne todo lo que no depende de la
respuesta de Desafíos Prácticos.

## Decisión anterior

- El golden set sintético era un placeholder: rotaba 3 conversaciones fijas y no traía notas.
- La especificación funcional (§6) y `EVALUADOR-IA.md` §8.2 decían que el modelo nunca produce la
  referencia.
- No existía un prompt detallado del evaluador: la calibración insertaba el `user_prompt` crudo.
- Había una sola función de modelo para evaluar, `EVALUATOR`.

## Motivo

En `TPI/CALIBRACION/` se acordó con el profesor y con Desafíos Prácticos que el docente escribe un prompt y
el sistema le devuelve un prompt detallado y un golden set precargado con las notas que pondría la IA. El
docente los aprueba o los edita. Además, el evaluador de desafíos prácticos necesita su propio modelo,
separado del evaluador del tutor.

## Regla vigente

1. **Notas sugeridas por la IA, solo en DRAFT** (reemplaza a la spec §6 y `EVALUADOR-IA.md` §8.2). La IA
   propone `reference_scores` y `score_justifications`, pero nada entra al golden set oficial sin que el
   docente cargue el caso, confirmando o editando las notas, con el flujo de siempre. El flujo de
   publicación y PAR-14 no cambian.
2. **`PRACTICAL_GRADER`.** Es una función de modelo propia, asignable global y por curso.
   - Rige apenas se asigna, sin calibración en este servicio.
   - Tiene su propio tope diario en el AI Gateway.
   - V170 amplía los CHECK de nombres de función.
   - Todavía no la invoca nadie. En la UI, `EVALUATOR` pasa a llamarse «Evaluador Tutor».
3. **Prompt detallado y golden set asistido.** Son asíncronos (`202` y consulta por id) porque el API
   Gateway corta a los 3 s. Usan la tabla `evaluator_authoring_jobs` (V171), la función `GENERATOR` y la
   propiedad `llm.evaluation.detailed-prompt.enabled`, apagada por defecto. Flujo y reglas en
   [14-prompt-detallado-y-golden-set-asistido](../03-capacidades-de-ia/golden-set-y-calibracion/14-prompt-detallado-y-golden-set-asistido.md).
4. **Prompt aprobado por versión de rúbrica (V172).**
   - Se guarda con su origen (`GENERATED` o `EDITED`, lo decide el servidor), quién lo aprobó y cuándo.
   - Queda congelado al publicar la versión.
   - La calibración lo prefiere al `user_prompt`.
   - La fórmula del hash del perfil no cambia: cambiar el prompt exige otra versión de rúbrica.
5. **Núcleo interno de inferencia.** Implementa la máquina de estados, el gasto separado de la ejecución, la
   idempotencia según `MENSAJE-3`, la reconciliación sin reenvío y el validador de un subconjunto propio de
   JSON Schema. No tiene endpoint, tabla ni beans: el contrato con Practical sigue abierto.

## Contratos y base de datos

- **Migraciones aprobadas por Lucas el 21 y 22/10:**
  - V170: CHECK de funciones.
  - V171: `evaluator_authoring_jobs`.
  - V172: columnas `detailed_prompt*` en `rubric_version_v2`.
- **`llm-service.openapi.yaml`, cambios aditivos aprobados:**
  - `practical_grader` en los enums de funciones.
  - `evaluation-prompt-drafts` (POST y GET).
  - `synthetic-golden-set-cases`: body opcional, respuesta `SyntheticGoldenSetProposal` y GET por id.
  - `rubrics/{versionId}/detailed-prompt` (PUT y GET).
- **Sin cambios** en `ATTEMPT_CLOSED`, el AsyncAPI ni el contrato de inferencia (`wt-inferencias-openapi`).

## Evidencia de prueba

Ver la sección «Gate» del PR. Por fase se corrieron:

- las pruebas focalizadas;
- Checkstyle y PMD de `app` y `provider-fake`;
- las pruebas de contrato y arquitectura (`OpenApiContractTest`, `ContractCoherenceTest`,
  `OpenApiSecurityConsistencyTest`, `ContractSnakeCaseTest`, `ArchitectureTest`).

La cobertura de los paquetes nuevos con pruebas unitarias va del 96 al 100 %. Los IT (`PracticalGraderAssignmentIT`,
`EvaluationPromptDraftIT`, `EvaluationPromptDraftDisabledIT`, `GoldenSetAssistedIT`, `RubricDetailedPromptIT`)
necesitan Docker.
