# Cierre blindado contra Motor — retención, liberación aislada y poll de Kafka

**Fecha:** 2026-11-19 · **Rama:** `feature/es-a2` (practice: `feature/es-a2-practice`) · **Contrato:** sin cambios · **Migración:** ninguna

Cierra los defectos C4, C5 y C6 de `ESTADO-Y-PENDIENTES` y la decisión 11 (plazo de Motor y retención).

## El problema

Motor cierra un intento práctico a las 24 h de la entrega (parámetro `t03.correction.practical_deadline_hours`,
por organización). Si llm retiene una nota dudosa para el docente y no la libera antes, el alumno queda sin nota
de IA. Tres cosas podían fallar en silencio: el plazo de retención era fijo, un solo intento imposible de liberar
frenaba a todos los demás, y el alumno veía "En revisión" para siempre.

## De dónde sale el plazo de Motor

Se leyó `tpi-engine-challenge` (solo lectura). El plazo lo resuelve `AttemptExpirationProperties.getPracticalDeadline(orgId)`
desde un parámetro dinámico por organización que le llega a Motor por `administration.events` (Backoffice). llm no
consume ese bus, y ni `ATTEMPT_CLOSED` (solo trae `submissionDatetime`) ni ningún evento o consulta de Motor lo
exponen. **No hay forma limpia de conocerlo sin un contrato nuevo**, así que no se inventó ninguno: se configura en
llm y hay que mantenerlo alineado con Motor.

## Qué cambió en llm

- **Retención derivada** (`ReviewHoldPolicy`). `hold = min(tope, plazo de la organización − margen)`, desde el cierre del
  intento. Propiedades bajo `llm.evaluation.review`:

  | Propiedad | Default | Qué es |
  |---|---|---|
  | `hold` | `PT20H` | Tope de la retención (decisión vigente del 1a) |
  | `safety-margin` | `PT1H` | Cuánto antes del cierre de Motor se libera |
  | `min-window` | `PT1H` | Si queda menos para revisar, no se retiene |
  | `motor-deadline` | `PT24H` | Plazo de Motor para toda organización sin valor propio |
  | `motor-deadlines` | vacío | `orgId=PT12H,orgId=PT30H`: plazo de las organizaciones que lo cambiaron en Motor |

  Con los defaults nada cambia para una organización de 24 h (20 h). Una de 12 h retiene 11 h.
- **Sin dato de cierre, no se retiene.** Antes el reloj corría desde "ahora" y podía pasar de 24 h. Ahora queda
  `NOT_HELD` y se publica `SCORE_CALCULATED`. Un intento diferido no trae el cierre pero sí cuándo entró en la cola
  (ya se usaba): ese valor cuenta como dato de cierre.
- **Liberación aislada** (`EvaluationDoubtReleaseWorker`). Cada duda se libera en su propia transacción
  (`EvaluationDoubtReleaseService.releaseDue(attemptId)`, con `SKIP LOCKED`). La que falla se registra, se aparta con
  backoff exponencial (1 min a 15 min) y se sigue reintentando; las demás no esperan. El listado excluye las que están
  en espera, así la más vieja no tapa a las otras. Tras `release-max-failures` (5) fallas seguidas se marca para
  alarma. El backoff vive en memoria: si el proceso reinicia, se reintenta enseguida.
- **Alarma.** Gauge `llm.evaluator.review.overdue` (notas vencidas hace más de `overdue-grace`, 5 min, sin liberar),
  gauge `llm.evaluator.review.release.alarmed` (intentos que fallan `max-failures` veces o más) y contador
  `llm.evaluator.review.release.failures`; además un `ERROR` en el log en cada pasada con vencidas sin liberar.
  Hay que alarmar con `overdue > 0` (valor `-1` = no se pudo contar).

## C6: el poll de Kafka con el equipo

El peor intento del equipo hace, una detrás de otra, hasta 5 llamadas de A, la de B y la del árbitro, y cada una puede
gastar su timeout y un reintento: `(5 + 1 + 1) x 2 x 90 s = 21 min`. Era más que `max.poll.interval.ms` (20 min) y el
test de consistencia modelaba 2 llamadas.

- `max-poll-records`: 3 a **1** (el hilo evalúa de a un registro: no se pierde throughput y un rebalanceo reentrega
  uno solo).
- `max.poll.interval.ms`: 20 min a **30 min**.
- `llm.evaluation.deferred-retry.lease-minutes`: 10 a **30**. Con 10 min otra réplica podía reclamar un intento que
  todavía se estaba evaluando.
- `EvaluationKafkaPollConsistencyTest` calcula el peor intento con el tope real de la regla escalonada y exige las dos
  desigualdades (poll y lease).

## Practice (`tpi-practical-challenge`)

`AiEvaluationQueryService`: `UNDER_REVIEW` vence igual que `PENDING`. Pasado `app.llm.evaluation.under-review-timeout`
(default `PT24H`, contado desde la última escritura de la fila) la lectura responde `NOT_EVALUATED` con
`EVALUATION_TIMED_OUT`, el mismo motivo que ya conoce el front, en vez de "En revisión" eterno. La lectura no escribe:
un `SCORE_CALCULATED` tardío sigue reemplazando la respuesta.

## Fuera de alcance

La fuente definitiva del plazo sería un evento o una consulta de Motor (o que Backoffice publique el parámetro y llm lo
consuma). Es una decisión de contrato aparte. Mientras tanto, cambiar `t03.correction.practical_deadline_hours` de una
organización en Backoffice obliga a cambiar `motor-deadlines` en llm.
