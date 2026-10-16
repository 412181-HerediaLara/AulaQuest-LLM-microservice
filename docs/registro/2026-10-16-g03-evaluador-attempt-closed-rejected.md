# G03 Evaluador: avisar a Tema 05 cuando se rechaza un ATTEMPT_CLOSED — 2026-10-16

Registro de la rama `feature/attempt-closed-rejected`. Contrato aprobado por Lucas Quevedo Jaime el 2026-10-16
antes de implementar. Responsable: Lucas Quevedo Jaime (G03 Evaluador).

## 1. Decisión anterior y motivo

Antes, un `ATTEMPT_CLOSED` inválido iba solamente a la tabla `event_dead_letter` y no salía nada por Kafka.
Desafíos Prácticos (Tema 05) nunca se enteraba de que su mensaje estaba mal y el intento quedaba sin nota y sin
explicación. Ahora el rechazo sigue yendo a `event_dead_letter` y, además, se encola `ATTEMPT_CLOSED_REJECTED`
en el outbox, dentro de la misma transacción, para que Tema 05 lo reciba por `llm.events`.

## 2. Regla vigente

| Tema | Regla |
|---|---|
| Evento | `ATTEMPT_CLOSED_REJECTED` en `llm.events`, publicado por el outbox (`KafkaEventProducer` → `event_outbox` → `EventOutboxRelay`), igual que `SCORE_CALCULATED`. AsyncAPI v9.6.0, cambio aditivo. |
| Payload | `attempt_id`, `course_cohort_id` y `original_event_id` (UUID o `null` si no se pudo leer), más `reason_code` y `reason`. Sin transcript, `learner_id`, `challenge_id`, valor crudo ni texto de excepción. |
| `reason_code` | `MALFORMED_JSON`, `INVALID_EVENT_ID`, `INVALID_EVENT_VERSION`, `INVALID_TIMESTAMP`, `INVALID_PRODUCER`, `INVALID_TRACEPARENT`, `INVALID_REQUEST_ID`, `INVALID_PAYLOAD`, `CALIBRATION_NOT_ASSIGNED`. `reason` es un texto fijo por código (`AttemptClosedRejection`). |
| Key | `attempt_id`; si no se pudo leer, `original_event_id`; si tampoco, un UUID nuevo. La key recibida no se reusa porque viene de afuera y `event_outbox.message_key` es `NOT NULL` de hasta 200 caracteres. |
| Correlación | `traceparent` hijo y `X-Request-Id` del mensaje rechazado, que llegan por el MDC que ya cargaba el listener. Si el rechazo es justamente `INVALID_TRACEPARENT` o `INVALID_REQUEST_ID`, sale un traceparent raíz o un `X-Request-Id` nuevo. |
| Duplicados | Los rechazos del envelope o de los headers ocurren antes de reservar el `event_id`, así que si el bus reentrega el mensaje se anuncian de nuevo (*at-least-once*; Tema 05 deduplica por `original_event_id`). `INVALID_PAYLOAD` y `CALIBRATION_NOT_ASSIGNED` van después de reservar y se anuncian una sola vez. |
| Bucle | El listener ignora todo `event_type` distinto de `ATTEMPT_CLOSED`, así que no consume su propio rechazo. |
| Dead-letter | Sin cambios: mismos motivos y mismo `sendRedacted`. |

Sin migraciones, sin DDL, sin dependencias nuevas. El contrato de `ATTEMPT_CLOSED` no cambió.

## 3. Código y documentos

- Nuevos: `AttemptClosedRejection` (enum de códigos), `AttemptClosedRejected` (payload),
  `AttemptClosedRejectionNotifier` (dead-letter más outbox).
- `PracticeAttemptClosedListener`: recibe el notificador en lugar de `DeadLetterPublisher` (sigue con 6 parámetros);
  `rejection(...)` devuelve el código junto al texto de dead-letter.
- `docs/contracts/llm-service.asyncapi.yaml` v9.6.0: mensaje `attemptClosedRejected`, operación
  `publishAttemptClosedRejected`, schema `AttemptClosedRejectedEvent`, la key y el DLT en el canal, e historial.
- Tests: `PracticeAttemptClosedListenerTest` (cada motivo emite el evento y sigue yendo a dead-letter, el payload
  inválido duplicado se anuncia una sola vez, el duplicado válido no anuncia nada, el propio evento se ignora y el
  caso feliz no emite rechazos), `AttemptClosedRejectionNotifierTest` (cable snake_case con nulos explícitos y sin
  transcript, fallback de la key, ids que no son UUID), `AttemptClosedRejectedAsyncApiContractTest` (el YAML y el
  código coinciden) y `RequestIdAsyncApiContractTest` actualizado a 9.6.0.

## 4. Qué tiene que confirmar Tema 05

1. Que va a consumir `ATTEMPT_CLOSED_REJECTED` de `llm.events` filtrando por `event_type`, con la key descrita.
2. Que acepta el enum de `reason_code`; los valores nuevos se agregarían solo de forma aditiva.
3. Que deduplica por `original_event_id`, porque la entrega es *at-least-once*.
4. Qué hace con el intento: reenviar un `ATTEMPT_CLOSED` corregido con un `event_id` nuevo, o marcarlo con error.
5. Hasta que confirme, la operación queda marcada en el AsyncAPI como propuesta a Tema 05.

## 5. Abierto

- `docs/contracts/equipos/tema-05-desafios-practicos.md` (filas de la tabla de rechazos y el punto 🟡
  «Reintentos / dead-letter») sigue diciendo que el rechazo queda solo en `event_dead_letter`. Se actualiza
  cuando Tema 05 dé su conformidad.

## 6. Evidencia de prueba (2026-10-16)

- `git diff --check`: sin errores. `./mvnw clean compile`: BUILD SUCCESS.
- `./mvnw test -pl app -am -Dtest='AttemptClosed*Test,PracticeAttemptClosedListenerTest,*AsyncApiContractTest'`:
  302 tests, 0 fallas.
- `./mvnw -pl app -am compile checkstyle:check pmd:check`: 0 violaciones.
- `./mvnw verify` con Docker arriba: Checkstyle y PMD sin violaciones; 5480 tests unitarios con 1 falla y 993
  IT con 1 falla, las dos ajenas a este cambio. Con `-Dmaven.test.failure.ignore=true`, que corre los mismos
  tests, JaCoCo informa «All coverage checks have been met».
  - `RagAlertsPromtoolTest` (exit 127): con Docker disponible, el test lanza `bash` desde Java; en Windows eso
    resuelve a `System32\bash.exe` (WSL), que no ve la ruta `D:\…` del script. Es del entorno local.
  - `CalibrationVerificationFlowIT.operationalFailureWhenProviderMetadataUnavailable` (quedó en `RUNNING`):
    corrida sola pasa 7/7. Depende del orden de ejecución y del estado compartido, no de este cambio.
