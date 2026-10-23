# G03 Evaluador: la rúbrica sale de la calibración vigente — 2026-10-15

> **Reemplazado en parte el 2026-10-23** por
> [`2026-10-23-g03-rubrica-del-curso-o-institucional.md`](2026-10-23-g03-rubrica-del-curso-o-institucional.md):
> sin calibración vigente, o con una calibrada modular y las modulares apagadas, el intento se evalúa con la
> rúbrica institucional en vez de diferirse. Las filas «Sin calibración», «Modular» y la parte de «Estado» que difería
> se conservan como decisión anterior.

Registro de la rama `feature/evaluador-rubrica-desde-calibracion`. El evaluador deja de usar una rúbrica global
fija cuando se enciende un interruptor nuevo; con el interruptor apagado (por defecto) nada cambia.

## 1. Qué cambió

| Tema | Regla vigente |
|---|---|
| Interruptor | `llm.evaluation.rubric-from-calibration.enabled` (`LLM_EVALUATION_RUBRIC_FROM_CALIBRATION_ENABLED`), apagado. Apagado se usa `llm.evaluation.rubric-version-id` como hasta ahora. |
| Resolución | Encendido, por intento: la calibración asignada al `challenge_id` (`challenge_calibration_assignments`, mismo curso); si no hay asignación o el evento no trae `challenge_id`, la activa del curso (`active_calibrations`). Se toma su `rubric_version_id`. |
| Estado | Solo cuenta una calibración `PASSED`. Una asignación al desafío que no está aprobada **no** cae a la del curso: el intento se difiere. |
| Dimensiones | Se evalúa con las 1..N dimensiones de esa versión (`rubricKindOf` + `effectiveDimensions`, el mismo camino de siempre). `SCORE_CALCULATED` sale con su `rubric_version_id`, `rubric_kind` y `dimensions`. |
| Sin calibración | No hay rúbrica por defecto: se difiere con `SCORE_DEFERRED` y motivo `RUBRIC_UNAVAILABLE`; el reintento automático (`deferred-retry`) lo retoma cuando exista calibración. |
| Modular | Una rúbrica `MODULAR_CUSTOM` sigue detrás de `llm.evaluation.modular-rubrics.enabled`: apagado se difiere igual (`RUBRIC_UNAVAILABLE`). |

## 2. Decisiones

- **Motivo `RUBRIC_UNAVAILABLE`, no uno nuevo.** El enum de `reason` del AsyncAPI es cerrado (`MODEL_UNAVAILABLE`,
  `INVALID_MODEL_RESPONSE`, `RUBRIC_UNAVAILABLE`); `CALIBRATION_MISSING` habría exigido cambiar el contrato con Tema 05.
  Sin calibración vigente, «la rúbrica no está disponible» es exacto. No se tocó ningún contrato.
- **Corrección de un defecto latente:** `SCORE_CALCULATED` publicaba siempre el `rubric_version_id` configurado aunque
  la evaluación usara otra versión; ahora publica la versión realmente aplicada (igual con el interruptor apagado).
- La compuerta de calibración (`llm.evaluations.calibration-gate-enabled`) es independiente y sigue apagada.
- Sin migraciones ni DDL: solo lecturas sobre tablas existentes (`llm.challenge_calibration_assignments`,
  `llm.active_calibrations`, `llm.calibration_runs`).

## 3. Código

- `CalibratedRubricPort` / `CalibratedRubricAdapter` (JDBC, solo lectura).
- `AttemptEvaluationService`: `PromptSources` suma `calibrated`; `null` (flag apagado) evalúa con la rúbrica
  configurada. El interruptor se lee en `AttemptEvaluationServiceConfig`; `EvaluationConfig` no cambia.
- Documentación: variable en `ADR-003` y comentario de `rubric-version-id` en `application.yml`. El contrato con
  Tema 05 (`docs/contracts/equipos/tema-05-desafios-practicos.md`, línea 292) **no se tocó**: sigue diciendo que la
  rúbrica sale de `rubric-version-id`, cierto con el interruptor apagado; se ajusta con su conformidad.
- Tests: `AttemptEvaluationFromCalibrationTest` (desafío, solo curso, sin calibración, 2 dimensiones, modular con
  interruptor apagado, interruptor apagado) y `CalibratedRubricAdapterIT` (precedencia y estados contra Postgres).

## 4. Abierto

- **Tema 05** (`ATTEMPT_CLOSED` y `SCORE_CALCULATED`): hoy solo acepta `DEFAULT_INSTITUTIONAL` con las 5 claves; no
  encender el interruptor con rúbricas de otras dimensiones hasta su conformidad sobre `dimensions` como mapa libre.
  Sin `challenge_id` en el evento (pendiente de #4463) solo se resuelve por curso.
- **Calibración de prueba:** sembrarla por API o SQL queda a decisión de Lucas; el SQL requiere su OK.
