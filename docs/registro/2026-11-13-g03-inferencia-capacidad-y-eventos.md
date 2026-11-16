# Inferencia de Desafíos Prácticos: capacidad ante ráfagas, fallos del proveedor y aviso por evento

Fecha: 2026-11-13. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/practical-inference-parallel-lane` (desde `origin/develop` 1825a93fc).
Contratos: `llm-service.asyncapi.yaml` 9.23.0 → 9.24.0 (aditivo). Migración Flyway: V267 (aprobada por Lucas el 13/11).

## Decisión anterior

- El worker corría las inferencias **de a una**, en el hilo único de `@Scheduled` que comparte con el outbox y los
  reintentos del evaluador: un lote de 10 inferencias lentas frenaba la publicación de los `SCORE_*`.
- Ante un 429, cada operación insistía por su cuenta cada `retry-backoff` (60 s), sin frenar la fila.
- La ventana de reintento (`provider-retry-window`, 25 min) se medía **desde la aceptación**. Límite conocido del
  [registro del 03/11](2026-11-03-g03-inferencia-reintento-error-proveedor.md): una operación que hizo fila 24 min sin
  fallar y recibía su primer 5xx fallaba casi enseguida.
- Practical se enteraba del resultado solo consultando por HTTP.

## Motivo

Una clase entera entregando a la vez no entra. Con una corrección a la vez, el práctico N espera N × la latencia del
modelo, y cada entrega puede generar dos inferencias (corrección y revisión semántica). Del lado de Practical
(`origin/develop` 2a2237ae6) la consulta por HTTP solo es frecuente los primeros 10 min (`poll-window`); después
vuelve a mirar a las 6 h, y a los 30 min manda el ítem a revisión docente (`external-recovery-window`). Una inferencia
que termina al minuto 12 se pierde igual. En el servidor no hay historial para medir latencias: `inference_operations`
estaba vacía el 13/11.

## Regla vigente

Todo queda **apagado por defecto**: sin tocar la configuración, el servicio se comporta como antes.

| Palanca | Propiedad (`llm.inference.practical.*`) | Por defecto | Encendida |
|---|---|---|---|
| Carril propio | `concurrency` | `1`: en serie, en el hilo de los workers | Con 2 o más, las inferencias corren en hilos `practical-inference-N`; el worker reclama solo tantas como lugares libres hay |
| Pausa ante 429 | `rate-limit-pause.base` y `.max` | `PT0S` (apagada) y `PT60S` | Tras un 429 nadie llama al proveedor durante la pausa; se duplica con cada 429 seguido hasta `max` y vuelve a `base` con la primera respuesta |
| Ventana desde el primer fallo | `provider-retry-window-from-first-failure` | `false`: desde la aceptación | La ventana corre desde el primer fallo del proveedor de esa operación (`provider_wait_started_at`) |
| Aviso por evento | `events.enabled` | `false`: no se encola nada | Cada estado terminal encola `INFERENCE_COMPLETED`, `INFERENCE_FAILED` o `INFERENCE_CANCELLED` en `llm.events` |

Detalles que conviene tener presentes:

1. **Carril.** El lugar se reserva antes de reclamar la fila, así que ninguna operación queda tomada esperando un
   hilo. `reconcile()` y `purge()` siguen en el hilo de los workers. El tope real es el cupo por minuto de la cuenta
   del proveedor, que hoy `practical_grader` comparte con el tutor y authoring.
2. **Pausa.** Es una sola para todos los cursos y vive en memoria: un 429 de un curso con key propia frena a los
   demás hasta `max`, y un reinicio la borra. El proveedor no informa `Retry-After`, por eso la espera es fija. Una
   operación pausada queda `WAITING/MODEL_UNAVAILABLE` sin llamar al proveedor y **sin** empezar su ventana.
3. **Ventana.** `provider_wait_started_at` se anota siempre (también con la palanca apagada) la primera vez que el
   proveedor no atiende la operación o su breaker está abierto, y no se pisa. Con la palanca encendida, una
   operación sin esa marca nunca vence. Estados y motivos del contrato no cambian.
4. **Evento.** Es un aviso: lleva `inference_id` (también la Message Key), `course_cohort_id`, `caller_service`,
   `status`, `failure_code` (solo con `FAILED`) y `external_reference`. No lleva la salida ni el costo. Se encola
   **después** de guardar el estado; si no se pudo encolar queda un `WARN` y el estado no cambia. El `GET` sigue
   siendo la fuente de verdad y el consumidor conserva una consulta lenta de respaldo.

Vuelta atrás: `concurrency=1`, `rate-limit-pause.base=PT0S`, `provider-retry-window-from-first-failure=false` y
`events.enabled=false`. La columna de V267 es nullable y el código anterior no la lee.

## Contratos y base de datos

- **V267** (`inference_provider_wait_started_at`): `ALTER TABLE llm.inference_operations ADD COLUMN
  provider_wait_started_at TIMESTAMPTZ`. Sin default, sin índice, sin datos que migrar.
- **`llm-service.asyncapi.yaml` 9.24.0**: mensaje `InferenceStatusChanged`, esquema `InferenceStatusEvent` y operación
  `publishInferenceStatus`. Aditivo. `ATTEMPT_CLOSED` y el OpenAPI no cambian.
- **Pendiente con Tema 05:** consumir el evento, no dejar de consultar pasados los 10 min y revisar su ventana de
  30 min. La propuesta va como PR a su repositorio.

## Antes de encender

- **Eventos:** hoy el aviso se encola después de guardar el estado, fuera de su transacción. Antes de poner
  `events.enabled=true` hay que encolarlo en la misma transacción que el cambio de estado.
- **Pool de conexiones:** cada hilo del carril toma conexiones JDBC; al subir `concurrency`, dimensionar el pool de
  Hikari (`maximum-pool-size`) con al menos `concurrency` más lo que ya usan los workers y la API.

## Fuera de alcance

Batch API del proveedor: promete horas y hay un alumno esperando; además el AI Gateway no tiene esa abstracción y la
reserva y liquidación de presupuesto habría que rehacerlas.

## Evidencia de prueba

| Comando | Resultado |
|---|---|
| `git diff --check` | ok |
| Unitarios focalizados (`PracticalInferenceWorkerTest`, `ProviderRateLimitPauseTest`, `ProviderRetryWindow*Test`, `InferenceUseCasesTest`, `GatewayPracticalGraderModel*Test`, `InferenceStatusEventsTest`) y contratos (`*AsyncApiContractTest`) | 319 tests, 0 fallas |
| IT `PracticalInferenceIT` y `PracticalInferenceDisabledIT` (palancas apagadas, Postgres real) | 15/15 y 1/1 |
| IT `PracticalInferenceCapacityIT` (nuevo: evento en el outbox, V267 y ventana desde el primer fallo) | 2/2 |
| IT de upgrade tras mergear `develop` y renumerar a V267 (`GatewayEconomicUpgradeIT`, `ByokMigrationUpgradeIT`, `CreditMarketChannelIT`) | 16/16, 8/8 y 45/45 |
| `./mvnw verify`, Checkstyle, PMD, JaCoCo | **No corridos** |
