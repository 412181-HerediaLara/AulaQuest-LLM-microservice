# Estado real de la integración de `ATTEMPT_CLOSED` (2026-10-10)

Qué hace hoy `llm-service` con un `ATTEMPT_CLOSED` de Tema 05, según `develop` en `0382908d` más la rama
`feature/evaluador-resultado-sin-nota` (lectura de `outcome` y `SCORE_NOT_EVALUATED`, todavía sin mergear). Lo que
se acordó y no está implementado figura en la
[propuesta](../../../contracts/equipos/propuesta-attempt-closed-t05-t07.md). Cada afirmación lleva archivo y línea
o test. La integración **no se probó con un cierre real de Tema 05**
(ver [procedimiento](procedimiento-primer-cierre-real.md)).

## 1. Qué se consume y qué se ignora

| Qué | Comportamiento | Evidencia |
|---|---|---|
| Tópico y grupo | `llm.events`, grupo `tema-07-llm-service-group`, solo con `llm.kafka.enabled=true` | `PracticeAttemptClosedListener.java:37,43,90` |
| Otro `eventType` | Se ignora sin reservar ni dead-letter | `:107-111`; `otherEventTypesOnTheSameTopicAreIgnoredWithoutReservingOrDeadLettering` |
| Campos que lee del payload | `attemptId`, `courseCohortId`, `learnerId` (UUID) y `transcript` (array); `challengeId` opcional | `:278-293` |
| `courseId`, `conversationId`, `closeReason` | No se leen | `:278-293` |
| `transcript` | Cada turno se lee por `role`, `content` y `outcome`; no se leen `position`, `at` ni `interactionId` | `EvaluatorTranscriptScreen.java:38,106,118`; `EvaluableTranscript.select` |
| Turno con `outcome: unavailable` | No va al modelo ni se penaliza; queda en la transcripción guardada. Sin `outcome` (v1) el turno cuenta como utilizable | `EvaluableTranscriptTest`; `AttemptEvaluationWithoutEvidenceTest.aQuestionWithoutHelpIsNotShownToTheModelButStaysInTheStoredTranscript` |

## 2. Qué se rechaza y adónde va

Todo rechazo se guarda en `llm.event_dead_letter` **antes** de reservar el `eventId`; no se publica en
`llm.events.DLT`. Eso se aparta de `contratos-kafka` §8, que espera el DLT del dominio: es un desvío de Tema 07,
no una excepción acordada con Tema 11. Desde el AsyncAPI 9.6.0 cada rechazo también encola
`ATTEMPT_CLOSED_REJECTED` en el outbox, en la misma transacción, para avisarle a Tema 05 (`AttemptClosedRejectionNotifier`;
`PracticeAttemptClosedListenerTest`). Los rechazos del payload y de calibración ocurren después de reservar el
`eventId`, así que se anuncian una sola vez.

| Motivo | Evidencia (línea / test) |
|---|---|
| JSON malformado | `:99-105`; `malformedEventsStillGoToDeadLetterBeforeReservingAnything` |
| Sin `eventId` o no UUID | `:202-206` |
| `eventVersion` ausente o distinto de 1 | `:207-209`; `anEventWithoutEventVersionOneGoesToDeadLetterBeforeReservingAnything` |
| `timestamp` ausente o no ISO-8601 UTC | `:210-212`; `anInvalidTimestampGoesToDeadLetterBeforeReservingAnything` |
| `producer` fuera de `tema-XX-nombre` | `:213-215`; `aProducerOutsideTheTemaServiceNamingGoesToDeadLetter` |
| `traceparent` o `X-Request-Id` ausente/inválido | `:216-223`; `anInvalidOrMissingTraceparentGoesToDeadLetter`, `aMissingBlankOrTooLongRequestIdGoesToDeadLetter` |
| Id no UUID o `transcript` no array | `:131-139`; `aPayloadWithANonUuidIdOrANonArrayTranscriptGoesToDeadLetter` |
| Desafío sin calibración asignada (solo con la compuerta activa) | `:170-182`; `aChallengeWithoutAssignedCalibrationGoesToDeadLetterAndIsNeverEvaluated` |

Nota: el rechazo por id inválido en el payload ocurre **después** de reservar el `eventId` (`:124-139`).

## 3. Duplicados, errores y reintentos

| Situación | Comportamiento | Evidencia |
|---|---|---|
| Mismo `eventId` dos veces | Se evalúa una vez; el segundo se registra y se descarta | `:124-129`; `aDuplicatedEventIsNotEvaluatedAgain`, `aMessageReceivedTwiceWithTheSameEventIdIsEvaluatedOnlyOnce` |
| Mismo `attemptId` con otro `eventId` | No se publica una segunda nota: el servicio de evaluación revisa el `attemptId` antes de evaluar (se prueba llamando al servicio, no pasando por el listener) | `AttemptClosedEvaluationFlowIT.theSameAttemptEvaluatedTwiceIsIgnoredByTheAttemptIdPreCheck` (una fila en `published_evaluations` y una en el outbox) |
| `transcript` vacío | No se llama al modelo; se publica `SCORE_NOT_EVALUATED` con `NO_CHAT` y el intento no queda con nota | `AttemptEvaluationWithoutEvidenceTest.anEmptyChatClosesWithoutGradeAndNeverCallsTheModel`; `AttemptClosedEvaluationFlowIT.anEmptyChatIsClosedOnceWithoutGradeAndNothingIsStoredAsAnEvaluation` |
| Solo turnos `unavailable` | Igual, con `NO_USABLE_TUTOR_RESPONSE` | `AttemptEvaluationWithoutEvidenceTest.onlyQuestionsWithoutHelpCloseWithoutGradeAsNoUsableTutorResponse` |
| Intento que ya cerró sin nota | No se publica nada de nuevo y un chat que llegue después no se evalúa. La marca es la fila `SCORE_NOT_EVALUATED` del outbox (sin migración), que la purga a los 30 días | `aSecondClosureOfAnAttemptThatAlreadyClosedWithoutGradePublishesNothing`; `aChatThatArrivesAfterTheAttemptClosedWithoutGradeIsNotEvaluated` |
| Error inesperado al evaluar | El intento va a la cola de reintentos y no se relanza | `:149`; `anUnexpectedExceptionFromEvaluationQueuesTheAttemptForRetryAndDoesNotRethrow` |
| No se puede encolar | La excepción sube y el bus reentrega | `ifTheAttemptCannotBeQueuedTheExceptionPropagatesSoTheBusRedelivers` |
| Falla la compuerta | La excepción sube; no se evalúa sin ella | `:145-148`; `ifTheGateFailsTheErrorPropagatesAndTheAttemptIsNeverEvaluatedWithoutIt` |
| Compuerta de calibración | `llm.evaluations.calibration-gate-enabled=false` por defecto | `application.yml` |
| Reintentos de diferidos | Hasta `llm.evaluation.deferred-retry.max-retries` (5), guardado en cada fila | `application.yml:165` |
| Esperas | `base × 2^n`, base 30 min, tope 240 min: 30 min, 1 h, 2 h, 4 h, 4 h | `DeferredEvaluationRetryWorker.RetryPolicy.delayAfter` (`:168`) |
| `attemptCount` de `SCORE_DEFERRED_RETRY_EXHAUSTED` | Reintentos hechos (`entry.retryCount()`), no ejecuciones totales | `EvaluationOutcomeRecorder.java:131-139` |
| Timeout de una llamada al modelo | 8 s (`llm.evaluation.timeout-ms`); sin tope total por ejecución | `application.yml:140` |

## 4. Lo que hoy no se cumple de lo acordado

Ya implementado en la rama `feature/evaluador-resultado-sin-nota` (ver la sección 3): lectura de `outcome` y
`SCORE_NOT_EVALUATED`. Sigue pendiente:

- **Límites del piloto:** no se valida cantidad de turnos, largo por turno ni tamaño del evento. No hay límites de
  Kafka configurados en el repo (solo `max-request-size` HTTP, `application.yml:34`).
- **`challengeId`:** opcional en el listener; el mapeo cohorte → curso no existe, por eso la compuerta no puede
  validar la calibración de un curso (bloquea #752; #761 ya revalida al reintentar cuando el aviso trae
  `challengeId`).
- **Dead-letter:** desde el PR #121 los rechazos de `ATTEMPT_CLOSED` guardan solo metadatos
  (`DeadLetterPublisher.sendRedacted`: ids, tamaño y SHA-256), no el cuerpo. Las filas anteriores pueden conservar
  `raw_value` y un trigger bloquea `UPDATE` y `DELETE`
  (`V38__event_outbox_drop_event_version_and_dead_letter.sql`): no se pueden purgar por intento. No existe
  `PAYLOAD_ERASED`. Publicar un sobre (metadatos y motivo, sin cuerpo) en `llm.events.DLT` está acordado con
  Tema 11 por escrito (2026-10-10) y **sin implementar**. Tema 11 no habilitará ACL en el broker: la mitigación
  acordada es que el sobre no lleve datos del alumno ni trazas de error en las cabeceras.

## 5. Lo que publica `llm-service`

Cada `SCORE_*` sale por el outbox con key `attemptId`, productor `tema-07-llm-service` y los headers `eventId`,
`eventType`, `traceparent` y `X-Request-Id` (`EventOutboxRelay.java:116-119`). El listener deja la correlación
del evento entrante en el MDC mientras evalúa, así que el `SCORE_*` hereda su `X-Request-Id` y trace-id
(`:140-154`; `theEvaluationRunsWithTheIncomingCorrelationInTheMdcAndItIsClearedAfterwards`).

## 6. Pendiente de verificar con el gateway

El contrato del gateway lista cinco headers de identidad y no `X-Delegated-User`, pero `IdentityHeaders` y los
endpoints de #4423 y #4424 lo exigen. **Pendiente de verificar contra el gateway real.** No se afirma que funcione.
