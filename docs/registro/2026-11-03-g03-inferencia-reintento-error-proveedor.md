# Inferencia de Desafíos Prácticos: log y reintento acotado de los errores del proveedor

Fecha: 2026-11-03. Épica «#345 · G03 Evaluador». Issue de Tema 05: `2026-P4-BE/tpi-llm#398`.
Rama: `fix/practical-provider-error-retry` (desde `origin/develop` 95da31e0a).
Contrato: sin cambios. Migración Flyway: ninguna.

## Decisión anterior

- Una llamada al proveedor que no salía se resolvía así (`ExecuteInference.dispatch`):
  - breaker propio abierto, tope diario o 429 sin cuota agotada: `WAITING`, y el worker la reintenta cada
    `llm.inference.practical.retry-backoff` (60 s) **sin tope**;
  - cualquier otra falla (un 5xx, un 408, un corte de conexión, una excepción sin código HTTP):
    `FAILED/PROVIDER_ERROR`, terminal, con el texto fijo «El proveedor rechazó el pedido.».
- La causa de ese rechazo se descartaba: no había log. En `llm.ai_call_log` quedaba el `PROVIDER_ERROR`
  con 0 tokens de salida y nada más.
- Un `POST` repetido con el mismo `inference_id` devuelve lo guardado, así que Practical no podía reintentar un
  `FAILED`; con un 502 pasajero la revisión se perdía y caía a revisión manual a los 30 min.

## Motivo

El 2026-11-03 a las 13:40:38 dos revisiones fallaron con `PROVIDER_ERROR` (830 ms y 71 ms), que por duración son
respuestas de error del proveedor y no timeouts. Una se reejecutó y la otra no. Con ~1/3 de `PROVIDER_ERROR`
y sin log no había forma de distinguir un error transitorio de uno del pedido.

## Regla vigente

1. **Log.** Cada llamada que no sale deja un `WARN` en `InferenceProviderFailures` con `inference_id`,
   curso-cohorte, proveedor/modelo, status HTTP y categoría (`ProviderFailureCategory`), clase de la excepción y si
   se reintenta. Sin prompts, sin contenido de alumnos, sin secretos y sin el mensaje del proveedor. Usa el MDC
   (`requestId`, `traceparent`) que el worker ya restaura por operación.
2. **Qué se reintenta** (pasa a `WAITING` con `waiting_reason = MODEL_UNAVAILABLE`, sin cobro y con la reserva
   liberada):
   - HTTP 5xx, 408 y 429 sin cuota económica agotada;
   - breaker propio abierto.
3. **Qué no se reintenta** (`FAILED/PROVIDER_ERROR` en el acto): los 4xx del pedido (400, 401, 403, 404, 422) y la
   cuota económica agotada. Los cortes de conexión, timeouts sin respuesta HTTP y fallas sin evidencia
   suficiente quedan en `OUTCOME_UNKNOWN`, conservando la reserva: el proveedor pudo haber generado y
   cobrado. No se reenvían ni se cae de la key personal a la de la plataforma. La metadata de transporte
   actual no distingue un fallo anterior al envío de un corte posterior a la aceptación; se elige el
   resultado incierto hasta contar con evidencia que permita liberar o reconciliar. El tope diario sigue esperando por `BUDGET_EXHAUSTED`, sin tope de tiempo.
4. **Cada cuánto.** Cada `llm.inference.practical.retry-backoff` (60 s), por el mismo worker.
5. **Hasta cuándo.** Hasta `llm.inference.practical.provider-retry-window` (**`PT25M`**, menor a los 30 min de
   Practical) medido desde `created_at`, que `llm.inference_operations` ya guarda (sin columnas nuevas). Vencida,
   un reintento que ya despachó pasa a `FAILED/PROVIDER_ERROR` **antes de reservar o llamar otra vez**,
   aunque el proveedor se haya recuperado. Libera la reserva después de ganar la transición de estado. La espera por presupuesto o por el modo del
   curso, y la falta de un modelo asignado, no tienen este tope.
6. **Qué devuelve el `GET`.** Durante la espera, `status: WAITING` con `waiting_reason: MODEL_UNAVAILABLE`. Al
   terminar mal, `status: FAILED` con `failure.code = PROVIDER_ERROR` y un `failure.detail` seguro
   (p. ej. «El proveedor no respondió en 25 min: HTTP 502 (PROVIDER_FAILURE)» o «El proveedor rechazó el pedido:
   HTTP 422 (INVALID_REQUEST)»). El detalle sale de `failure_detail VARCHAR(500)` (ya existía), pasado por
   `InferenceOperation.Detail`.
7. **Máquina de estados.** `ACCEPTED` y `WAITING` pueden pasar a `FAILED` (solo para vencer la ventana cuando la
   espera era por breaker abierto o por un error transitorio ya despachado). Un `FAILED` sigue siendo terminal: no se reabre con el mismo `inference_id`;
   Practical reenvía con un `inference_id` nuevo.

Límite conocido: la ventana cuenta desde la aceptación, no desde el primer error. Una operación que esperó
presupuesto o modo del curso durante más de 25 min y recién después recibe un 5xx falla en el primer error.

## Contratos y base de datos

- `llm-service.openapi.yaml`: sin cambios. `failure.reason` conserva su enum; `failure.detail` ya era un string.
- Se decidió **no** agregar `failure.retryable`: no hay dónde guardarlo sin una columna nueva. Practical reenvía con un `inference_id` nuevo ante cualquier `PROVIDER_ERROR`.
- Base de datos: ninguna migración. No se agregan valores al CHECK de `failure_reason` ni de `waiting_reason`.

## Evidencia de prueba original de la PR

`git diff --check`, `./mvnw clean compile` y `./mvnw verify` (Checkstyle, PMD, JaCoCo ≥ 90 %): BUILD SUCCESS, 0 fallas. `PracticalInferenceIT` 15/15.

## Verificación de las correcciones de revisión

- 63 pruebas unitarias de inferencia, clasificación y key personal: sin fallos, errores ni omitidas.
- `PracticalInferenceIT`: 15 pruebas sobre PostgreSQL real en Testcontainers, sin fallos, errores ni omitidas.
- El caso de ventana vencida verifica una sola llamada al modelo; las regresiones cubren reserva retenida,
  pérdida de conexión con key personal, proveedor recuperado y actualización concurrente de estado.
- Checkstyle y PMD: sin violaciones. `git diff --check`: sin errores.