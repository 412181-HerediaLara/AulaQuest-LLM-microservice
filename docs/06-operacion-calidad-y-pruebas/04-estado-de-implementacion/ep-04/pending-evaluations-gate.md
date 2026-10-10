# Compuerta de evaluaciones pendientes por falta de calibración — confirmado EP-04

- **Estado:** 🟢 Construida (para lo que hace) — **no es evaluación real, es una compuerta**
- **Épica:** **EP-04** (calibración) — confirmado en esta auditoría (2026-09-12), reemplaza la
  duda de [`pendiente-de-epica/course-evaluation-status.md`](pending-evaluations-gate.md)
  (archivo retirado, contenido migrado acá).
- **Código:** `CourseEvaluationStatusController`, `CourseEvaluationStatusRepository`,
  `EvaluationAvailabilityService`, `PendingEvaluationWorker`, `CalibrationWorkflowService`
  (`queue`/`resumeNext`).

## Por qué es EP-04 y no EP-06

El propio código lo dice: el Javadoc de `CourseEvaluationStatusController` es explícito — *"Status
for AI-usage evaluations only; this controller never exposes academic grading."* Lo que expone son
tres lecturas: la calibración activa de un curso, los desafíos con calibración asignada/bloqueada,
y las evaluaciones que quedaron en cola. **Ninguna calcula ni devuelve un puntaje.**

`EvaluationAvailabilityService.queueWhenUnavailable` y `CalibrationWorkflowService.queue`/
`resumeNext` implementan **una sola compuerta**: si el desafío de un intento no tiene calibración
activa válida (`hasValidCalibration`), el intento se encola (`pending_evaluations`) en vez de
intentar evaluarse; `PendingEvaluationWorker` (cada 5 s) reclama la cola y, apenas el desafío tiene
calibración válida, marca la fila `RUNNING` con `markRunning`.

**Y ahí termina.** `markRunning` solo cambia un estado en la base — no invoca ningún modelo, no
calcula ninguna dimensión, no persiste ningún puntaje. Es la mitad de un mecanismo: la parte que
"no evalúa hasta que hay con qué" está lista; la parte que "evalúa de verdad" no existe en ningún
lugar del código (ver [`../ep-06/evaluacion-y-apelacion.md`](../ep-06/evaluacion-y-apelacion.md)).

## Veredicto

| Pieza | Qué hace | Estado |
|---|---|---|
| Lectura de calibración activa / asignaciones / pendientes por curso | Tres `GET` de solo lectura, autorizados por curso | 🟢 |
| Compuerta "no evaluar sin calibración válida" | `queueWhenUnavailable` + `hasValidCalibration` | 🟢 (para lo que cubre — ver hueco abajo) |
| Reanudación de pendientes cuando aparece calibración válida | `PendingEvaluationWorker` + `resumeNext` | 🟡 solo cambia el estado a `RUNNING`; no dispara ninguna evaluación real después |
| Evaluación real del intento (dimensiones, puntaje, justificación) | — | 🔴 no existe en ningún lugar del código |

**Hueco no cubierto por esta compuerta:** el requisito real de EP-06 es "si el **evaluador**
(modelo/proveedor) está caído, la entrega se acepta igual y el puntaje llega después" — un fallo
de disponibilidad del modelo, no de calibración. Esta pieza solo cubre el caso "el desafío todavía
no tiene calibración asignada", que es un caso distinto (y más fácil) del que pide la épica.

## Actualización 2026-10-07 — US #367 (CA3)

- **El listener ya usa la compuerta.** `PracticeAttemptClosedListener` llama a
  `EvaluationAvailabilityService.queueWhenUnavailable` con el `challengeId` del `ATTEMPT_CLOSED`, que es
  **opcional**: sin él, o con la compuerta apagada, el intento se evalúa como siempre.
- **Apagada por defecto:** `llm.evaluations.calibration-gate-enabled=false`. **No activarla** hasta que
  `PendingEvaluationWorker` evalúe lo encolado: hoy solo reclama y marca `RUNNING` (la cola guarda ids, no la
  transcripción), así que con la compuerta encendida esos intentos quedarían sin puntaje. Resolverlo pide una
  tarea aparte con migración (misma raíz que #761).
- **Falla cerrada:** un desafío sin calibración asignada (`enqueue` devuelve `false`) lanza
  `CalibrationNotAssignedException`; el listener lo manda a `event_dead_letter` con el motivo
  `Desafío sin calibración asignada: <challengeId>` y registra un `ERROR`. Nunca se evalúa. El dead-letter es de
  solo escritura: la recuperación es manual, así que conviene una alerta sobre esa tabla.
- **La compuerta corre fuera de `AttemptEvaluationGuard`:** si falla por un error de BD, la excepción sube y el bus
  reentrega, en vez de evaluar sin calibración. Corre en la transacción del listener (sin `REQUIRES_NEW`).
- **Reintentos (tarea #761, 2026-10-10):** `deferred_evaluations` guarda ahora el `challenge_id` (V82, nullable) y
  `DeferredEvaluationRetryWorker` revalida la calibración antes de invocar al modelo, con la misma compuerta y el
  mismo interruptor. Con la compuerta apagada, o sin `challengeId`, no cambia nada. Si la calibración dejó de ser
  válida, el intento pasa a la cola de calibración pendiente (clave de idempotencia: el `attemptId`) y su fila
  diferida se cierra sin publicar otro `SCORE_DEFERRED`; esa cola sigue sin evaluar (ver arriba), así que con la
  compuerta encendida el intento queda esperando. Si el desafío ya no tiene calibración asignada no se evalúa y
  cuenta como reintento fallido (`CALIBRATION_NOT_ASSIGNED`): al agotarse sale `SCORE_DEFERRED_RETRY_EXHAUSTED`.
  No va a dead-letter para no perder la transcripción guardada.
- **Contrato:** `challengeId` **no está** en `llm-service.asyncapi.yaml`: es un evento de Tema 05 y falta su
  conformidad (#5041 / #4464). El código lo lee de forma tolerante.
