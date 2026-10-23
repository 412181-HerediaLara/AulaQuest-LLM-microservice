# El evaluador usa la rúbrica calibrada del profesor y, si no hay, la institucional

Fecha: 2026-10-23. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/evaluador-rubrica-institucional-sin-calibracion` (desde `develop` cd1a9a6ad).

## Decisión anterior

Registro [g03-evaluador-rubrica-desde-calibracion](2026-10-15-g03-evaluador-rubrica-desde-calibracion.md): con
`llm.evaluation.rubric-from-calibration.enabled=true`, un curso sin calibración vigente no tenía rúbrica por defecto.
El intento se difería con `RUBRIC_UNAVAILABLE`. Pasaba lo mismo con una calibración de rúbrica `MODULAR_CUSTOM` con las
modulares apagadas. Con la política `AI_USAGE` (5 reintentos, backoff de 300 s a 4 h), si nadie calibraba, el intento
terminaba en `RETRY_EXHAUSTED` y el alumno quedaba sin nota.

## Motivo

- El flag no se podía encender sin dejar cursos sin nota. En producción había una cohorte real sin calibración, con
  11 evaluaciones en 30 días.
- Modelo acordado con Lucas:
  - El admin arma las rúbricas institucionales y corre la calibración que aprueba el modelo.
  - El profesor recibe esas rúbricas y las cambia como quiera.
  - Para la nota se usa la rúbrica del profesor solo si la calibró. Si no la calibró, se usa la institucional.

## Regla vigente

1. Con el flag encendido, cada intento se evalúa con:
   1. la rúbrica de la calibración `PASSED` asignada al desafío;
   2. si no hay, la de la calibración activa del curso;
   3. si tampoco hay, la institucional (`llm.evaluation.rubric-version-id`).
2. Una calibración vencida no cuenta (por rúbrica nueva, golden set, skills o tiempo), porque la corrida queda `EXPIRED`.
   El curso vuelve a la institucional hasta que recalibre.
3. Una asignación al desafío que no está `PASSED` sigue sin caer a la del curso (`CalibratedRubricAdapter`), pero
   ahora cae a la institucional en vez de diferirse. Hoy no hay asignaciones por desafío y `ATTEMPT_CLOSED` no trae
   `challenge_id` (#4463).
4. Una rúbrica calibrada `MODULAR_CUSTOM` con `llm.evaluation.modular-rubrics.enabled` apagado también cae a la
   institucional, con un `WARN` que nombra el intento, la versión y el curso. Tema 05 sigue aceptando solo las
   5 claves institucionales.
5. Cada intento deja un `INFO` con el origen de la rúbrica (calibrada o institucional), la versión y el curso.
6. Con el flag apagado no cambia nada: siempre se usa la institucional.
7. Una rúbrica configurada inválida se sigue difiriendo con `RUBRIC_UNAVAILABLE`, como antes.

## Qué queda igual

- La compuerta de calibración (`llm.evaluations.calibration-gate-enabled`, #7804) sigue apagada y aparte.
- El contrato con Tema 05 (`docs/contracts/equipos/tema-05-desafios-practicos.md`) no se tocó. Igual que en el
  registro del 15/10, se ajusta con su conformidad.
- Desafíos prácticos (`PRACTICAL_GRADER`): fuera de alcance. El contrato 0.2.0 deja rúbricas y nota del lado de
  Prácticos.

## Código

- `EvaluationRubricChoice` (nuevo, `application/service`): elige la versión y deja el log.
- `AttemptEvaluationService.score` lo usa en lugar de `rubricVersionFor`.
- Comentarios: `application.yml` (bloque `rubric-from-calibration`), `compose.server.yaml` y `ADR-003`.

Sin migración, sin cambios en OpenAPI ni AsyncAPI, y sin dependencias nuevas.

## Documentos

- Corregidos: `ADR-003` (fila `LLM_EVALUATION_RUBRIC_FROM_CALIBRATION_ENABLED`), y el banner de reemplazo parcial
  en el registro [g03-evaluador-rubrica-desde-calibracion](2026-10-15-g03-evaluador-rubrica-desde-calibracion.md).
- Históricos que nombran la regla anterior y no se reescriben:
  [g03-evaluador-en-el-servidor](2026-10-15-g03-evaluador-en-el-servidor.md) y
  [g03-evaluador-usa-prompt-detallado](2026-10-22-g03-evaluador-usa-prompt-detallado.md).

## Encendido en el servidor (paso manual, con OK de Lucas)

1. En `.env`, `LLM_EVALUATION_RUBRIC_FROM_CALIBRATION_ENABLED=true`. Para que el modelo aprobado por la calibración
   institucional sea el EVALUATOR por defecto, `LLM_CALIBRATIONS_PROMOTE_EVALUATOR_ENABLED=true`.
2. Recrear con `docker compose -p llm-service -f compose.server.yaml up -d --no-deps llm-service`.
3. Avisar a Tema 05: `rubric_version_id` de `SCORE_CALCULATED` pasa a variar por curso. Las claves no cambian.
4. Vigilar:
   - los logs de origen de rúbrica;
   - que no aparezcan filas nuevas `RUBRIC_UNAVAILABLE` en `deferred_evaluations`.

Para volver atrás, apagar el flag.

## Evidencia

- Unitarios (`AttemptEvaluationFromCalibrationTest`, 6 tests):
  - sin calibración se usa la configurada, sin `SCORE_DEFERRED` ni fila diferida;
  - con una calibrada modular y las modulares apagadas, también la configurada;
  - con una calibrada de claves institucionales y las modulares apagadas, se usa la calibrada;
  - siguen pasando los casos de desafío, curso y flag apagado.
- Junto con `AttemptEvaluationServiceTest` (41), `AttemptEvaluationTeacherPromptTest` (8) y
  `AttemptEvaluationCourseBudgetTest` (6): 61 tests, 0 fallas.
- IT con Postgres `EvaluationRubricFallbackIT` (4/4):
  - un curso calibrado se evalúa con su rúbrica;
  - un curso sin calibración, con la institucional;
  - una calibración vencida con `CalibrationExpirationService.expireByRubric` vuelve a la institucional;
  - una calibrada modular con las modulares apagadas, a la institucional;
  - en ningún caso quedan filas diferidas.
- IT existentes sin cambios y en verde: `AttemptClosedEvaluationFlowIT` (10), `CalibratedRubricAdapterIT` (3),
  `EvaluationWithDetailedPromptIT` (2), `EvaluatorDownRecoveryIT` (15) y `ExplainedScoreFlowIT` (7).
