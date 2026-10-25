# G03 Evaluador: un curso sin IA no recibe respuesta (2026-10-24)

Fecha: 2026-10-24. Rama: `feature/evaluador-sin-ia-no-hace-nada` (desde `origin/develop` 738f80b48).
Responsable: Lucas Quevedo Jaime (G03 Evaluador). Sin migraciones. Contrato AsyncAPI 9.15.0: cambia lo que
recibe Motor, sin cambiar el schema (ver §5).

## 1. Decisión anterior

- Registro [2026-10-20 curso sin IA = cero LLM](2026-10-20-g03-curso-sin-ia-sin-llm.md), **D1**
  (`UNKNOWN` fail-closed): el evaluador trataba igual `NO_AI` y `UNKNOWN`; `EvaluationEngine.forCourse`
  devolvía `RULES` y el intento quedaba estacionado en `deferred_evaluations` con `RULES_ENGINE_PENDING`,
  esperando un motor de reglas que no está conectado.
- Registro [2026-10-17 motor según modo del curso](2026-10-17-g03-evaluador-motor-segun-modo-curso.md):
  `resumeRulesParked` solo despertaba los cursos que volvían a tener IA; los confirmados sin IA esperaban
  para siempre, con la transcripción guardada.
- Además, el chequeo de evidencia corría antes que el motor: un curso sin IA y sin chat publicaba
  `SCORE_NOT_EVALUATED NO_CHAT`.

## 2. Motivo

Decisión de Lucas: un curso con `ai_enabled = false` no recibe **ninguna** respuesta del evaluador. No hay
nota, ni evento, ni cola. Estacionar para siempre guardaba transcripciones sin propósito (contra D3, purga
al terminar) y anunciaba un motor que no existe. En cambio, si Cursos no responde (`UNKNOWN`) no se sabe si
el curso tiene IA: el intento espera y se reintenta, así no se pierden notas.

## 3. Regla vigente

Este registro deja sin efecto D1 del 2026-10-20 **solo para el evaluador de intentos y solo para `NO_AI`**.
El resto de D1 (cero gasto ante la duda) sigue igual: con `UNKNOWN` el evaluador tampoco llama a ningún modelo.
También deja sin efecto el reintento automático (D1 del evaluador) para los intentos de cursos sin IA.

| Modo del curso | Motor | Qué pasa |
|---|---|---|
| `AI_ENABLED` | `MODEL` | Igual que antes: se evalúa con el modelo por el AI Gateway. |
| `NO_AI` | `NONE` (nuevo) | `EvaluationOutcome.SKIPPED_NO_AI`. Sin `SCORE_*` (tampoco `SCORE_NOT_EVALUATED`), sin incidente, sin marca de revisión. Con el candado por intento tomado, y si el intento no estaba ya resuelto (con nota o sin ella), se cierra la fila del claim inicial (`markCompleted`), que purga la transcripción (D3). Un duplicado ya resuelto vuelve `COMPLETED` y no suma en la métrica. Solo cuenta `llm.evaluator.engine{mode=no_ai, engine=none}` y deja un log INFO con el `attemptId`, sin contenido del alumno. |
| `UNKNOWN` | `RULES` | Igual que antes: estacionado en `RULES_ENGINE_PENDING`, sin evento ni reintentos consumidos. |

- La decisión del motor va **antes** del chequeo de evidencia y del saneado, en `evaluate` y en `retry`.
  Un reintento de un intento cuyo curso pasó a sin IA (por ejemplo, diferido por `MODEL_UNAVAILABLE`) también
  se cierra sin responder; si era el último de su incidente, el incidente se resuelve sin `EVALUATOR_RECOVERED`.
- `resumeRulesParked`: con `AI_ENABLED` vuelve a la cola (como antes); con `UNKNOWN` sigue esperando; con `NO_AI`
  cierra las filas `RULES_ENGINE_PENDING` del curso (`DeferredEvaluationPort.completeParked`: `COMPLETED`,
  transcripción en `null`) sin publicar nada, **solo si Cursos lo sigue informando sin IA pasado un tiempo
  mínimo desde la primera lectura sin IA** (`NoAiConfirmation`, `llm.evaluation.no-ai-confirmation-minutes`,
  10 min por defecto; variable `LLM_EVALUATION_NO_AI_CONFIRMATION_MINUTES`). Cualquier otra respuesta en el
  medio reinicia la cuenta. La cuenta vive en memoria: un reinicio o cada réplica vuelven a empezar, lo que solo
  demora el cierre. Se loguea el `attemptId` de cada fila cerrada. La consulta no suma en la métrica.
- **Decisión aceptada (review del PR #319):** purgar es irreversible. Si un curso confirmado sin IA vuelve a
  tener IA, sus intentos ya cerrados no se pueden evaluar. Esto incluye las filas estacionadas con la regla
  anterior (D1 del 2026-10-20), que esperaban un motor de reglas que nunca se conectó. El tiempo mínimo evita
  que un dato mal cargado o un cambio pasajero de Cursos dispare la purga: con el worker cada 60 s, dos lecturas
  seguidas solas daban una ventana real de un minuto.
- **Una sola lectura en la rama directa (decisión aceptada):** la ventana de `NoAiConfirmation` protege solo a
  las filas estacionadas. Un intento nuevo, o un reintento que encuentra el curso `NO_AI`, se cierra y purga con
  esa única lectura: Cursos es la fuente de verdad, y estacionar cada intento de un curso sin IA devolvería la
  espera infinita con la transcripción guardada. El riesgo es que un dato mal cargado justo en ese instante
  pierda la transcripción de ese intento; no arrastra a los demás intentos del curso.
- **Métrica `llm.evaluator.engine`:** cuenta las pasadas que actúan con el motor (se omite, se estaciona o se
  evalúa), no la elección. Un duplicado ya resuelto, o un reintento que queda esperando calibración, no suma.
  La elección del motor sí consulta a Cursos en cada pasada, también en un duplicado (con la caché de 10 s).
- Consumidores de `EvaluationOutcome`: el listener de `ATTEMPT_CLOSED` ignora el resultado y confirma el
  mensaje; el worker de reintentos solo actúa con `DEFERRED`. `SKIPPED_NO_AI` hace ack sin efectos en ambos.
- Una reentrega de `ATTEMPT_CLOSED` de un intento ya omitido encuentra la fila `COMPLETED` y no hace nada.
- Carrera con una pasada `MODEL` en curso: el candado por intento dura solo la fase corta, pero la llamada al
  modelo la protege el lease del claim. Una reentrega no llega a la rama `NONE` (`claimInitial` choca con la fila
  existente), y si un reintento cierra la fila por `NONE`, la fila queda `COMPLETED` sin lease y la escritura de
  la pasada `MODEL` falla con `LostClaim`: no publica.
- `RulesEvaluator` sigue sin conectar. Los endpoints HTTP siguen respondiendo `409 ai_disabled`
  (`CourseAiDisabledException`); no cambian.
- El nombre `RULES_ENGINE_PENDING` queda por compatibilidad (métrica `llm.evaluator.deferred{reason=…}` y filas
  existentes); hoy significa «esperando que Cursos informe el modo».

Efecto aguas abajo: Motor ya no recibe `SCORE_NOT_EVALUATED NO_CHAT` de un curso sin IA, así que cierra en
neutro al vencer el plazo del práctico (24 h por defecto) en vez de hacerlo enseguida.

## 4. Fuentes y documentos

- Código: `EvaluationEngine`, `EvaluationEngineSelector`, `EvaluationAvailabilityService`,
  `EvaluationOutcomeRecorder`, `AttemptEvaluationService`, `AttemptEvidenceGate` (cierra el intento sin IA
  antes de mirar su evidencia), `DeferredEvaluationPort`,
  `EvaluationOutcomePersistenceAdapter`, `DeferredEvaluationRepository`.
- Documento V2 corregido: [`09-modo-ia-por-curso.md`](../03-capacidades-de-ia/09-modo-ia-por-curso.md)
  (fila del evaluador y hueco P1).
- Históricos relacionados: registros del 2026-10-17 y del 2026-10-20 citados en §1.

## 5. Contrato

`docs/contracts/llm-service.asyncapi.yaml` sube a **v9.15.0**: la descripción de `ATTEMPT_CLOSED` aclara que
un curso sin IA no produce ningún `SCORE_*` (tampoco `SCORE_NOT_EVALUATED`) y que, sin dato de Cursos, el
intento espera sin publicar. El schema no cambia, pero sí lo que recibe Motor (ver el efecto aguas abajo en §3):
por eso es versión minor y no patch. **Pendiente:** el OK del equipo de Motor en el PR #319.

## 6. Evidencia de prueba

- `AttemptEvaluationCourseEngineTest`: sin IA no hay modelo, evento, cola, incidente ni marca de revisión, y se
  cierra la fila; sin IA y sin evidencia tampoco sale `SCORE_NOT_EVALUATED`; reintento sin IA; `UNKNOWN`
  estaciona; `resumeRulesParked` reencola, cierra o deja esperando según el modo.
- `AttemptEvidenceGateTest`: con `NONE` toma el candado por intento, descarta duplicados ya resueltos y cierra
  sin mirar la evidencia.
- `NoAiConfirmationTest`: el curso se confirma sin IA solo pasado el tiempo mínimo; otra respuesta reinicia.
- `CourseWithoutAiEvaluationIT`: contra Postgres real, sin IA no hay outbox y la fila queda purgada; la
  reentrega no publica; sin dato espera, y se cierra solo si sigue sin IA pasados los 10 min (reloj adelantado).
- `EvaluationEngineTest`, `EvaluationEngineSelectorTest` (`NO_AI` → `NONE`, métrica `none`),
  `DeferredEvaluationRetryWorkerTest` (`SKIPPED_NO_AI` sin efectos), `DeferredEvaluationRulesParkingTest` y
  `RulesEngineParkingIT` (`completeParked` contra Postgres real).
- Gate: ver la descripción del commit/PR.
