# Evaluador de prácticos: breaker propio y espera ante una falla sin generación

Fecha: 2026-10-23. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/practical-grader-breaker-propio` (desde `develop` d768e4bdc).

## Decisión anterior

- El breaker del AI Gateway se identifica por proveedor (o por proveedor y key) y lo comparten todas las funciones.
- `PRACTICAL_GRADER` y el authoring de `GENERATOR` no informan la key, así que usan el mismo breaker
  (`openai-compatible`).
- Cualquier falla de la llamada que no fuera un timeout cerraba la inferencia como `FAILED/PROVIDER_ERROR`,
  que es terminal. Eso incluía el breaker abierto, un 429 del proveedor y el tope diario del gateway.

## Motivo

En producción (imagen develop-cd1a9a6, 23/10, 22:51 UTC) una ráfaga de 429 del generador abrió el breaker
compartido. El intento 9c94954a de un desafío práctico llegó en ese momento y quedó FAILED en 102 ms.
Practical marca un FAILED como rechazado y no lo vuelve a pedir.

Criterio de Lucas: la evaluación reacciona solo a sus propias llamadas. Lo que haga el generador no debe
cambiar el resultado de una corrección.

## Regla vigente

1. **Breaker propio.** `ModelFunction.ownBreaker()` (hoy solo `PRACTICAL_GRADER`) suma la función a la clave
   del breaker (`GatewayTargetRevision.breakerKey`), por ejemplo `openai-compatible|practical_grader`.
   - Lo abren solo las fallas de evaluar prácticos, y esas fallas no abren el breaker de las demás funciones.
   - Las otras funciones conservan su clave, así que la moderación sigue consultando por proveedor.
2. **Antes de despachar** (`InferenceModelPort.ready`), si el breaker propio está OPEN la operación queda
   `WAITING/MODEL_UNAVAILABLE`: no se reserva presupuesto ni se llama al modelo.
   - HALF_OPEN deja pasar, porque esa llamada es la prueba que vuelve a cerrar el breaker.
   - El alta (`available`) no cambia: el POST sigue respondiendo 202.
3. **Si la llamada falla sin generar nada y se puede reintentar**, la operación vuelve de `DISPATCHED` a
   `WAITING`, libera la reserva y el worker la vuelve a correr con el mismo `inference_id`.
   - El adaptador la clasifica en `InferenceProviderUnavailableException`.
   - Breaker propio abierto → `MODEL_UNAVAILABLE`.
   - 429 (`CAPACITY_LIMITED` sin `economicExhausted`) → `MODEL_UNAVAILABLE`.
   - Tope diario del gateway → `BUDGET_EXHAUSTED`.
   - Siguen terminales: cuota agotada (`insufficient_quota`), otros 4xx, 5xx y falla económica.
   - Un timeout sigue quedando `OUTCOME_UNKNOWN` y nunca se reenvía.
   - La vuelta conserva el plazo de despacho (`dispatch-lease`, 5 min) y el último `dispatched_at`.
4. La máquina de estados admite `DISPATCHED → WAITING`. `OUTCOME_UNKNOWN` sigue sin volver a despacharse.

## Contratos y base de datos

- **Sin migraciones ni cambios de esquema.** `WAITING` y `waiting_reason: MODEL_UNAVAILABLE/BUDGET_EXHAUSTED`
  ya existen en `llm-service.openapi.yaml` y en el borrador 0.2.0.
- **Cambia el significado de dos cosas:**
  - una operación `DISPATCHED` puede volver a `WAITING`, y entonces se puede cancelar de nuevo;
  - `FAILED/PROVIDER_ERROR` pasa a querer decir que el rechazo es permanente.
- La nota en la descripción de `WAITING` de los dos documentos queda pendiente de aprobación. No se editó.
- **Practical no necesita cambios.** Su `GradingWireResponseReader` trata `ACCEPTED`, `WAITING` y
  `DISPATCHED` como pendientes y sigue consultando con `GET` el mismo id.
  - Opcional: su `app.engine.grading.recovery.reconcile-delay` vale 6 h por defecto.
- El intento 9c94954a ya es `REJECTED` en Practical: hay que pedirlo de nuevo con otro `inference_id`.

## Evidencia de prueba

| Comando | Resultado |
|---|---|
| `git diff --check` | ok |
| Focalizados: `GatewayKeyAttributionTest`, `GatewayPracticalGraderModelTest`, `InferenceUseCasesTest`, `InferenceOperationTest`, `PracticalInferenceWorkerTest`, `PracticalInferenceServiceTest`, `CredentialEconomicAvailabilityTest` | 58 tests, 0 fallas |
| `./mvnw test -pl app -am -Dtest=PracticalInferenceIT` (Postgres real) | 12 tests, 0 fallas; incluye `DISPATCHED → WAITING` y la reanudación con el mismo id |
| `./mvnw clean compile` | BUILD SUCCESS |
| `./mvnw verify` | **No se completó**: se cortó a pedido. Lo que llegó a correr dio Checkstyle sin violaciones y PMD sin fallas, y encontró una falla en `GatewayTutorPolicyTest` (el mock del breaker no conocía la clave `fake\|practical_grader`). Se agregó el stub y la aserción no cambió |
| Tests unitarios de gateway, inferencia y workers (`Gateway*`, `ProviderBreakers*`, `Tutor*`, `ModelInvocation*`, `Credential*`, `Inference*`, `PracticalInference*`) | 121 clases, 957 tests, 0 fallas |
| `./mvnw compile checkstyle:check pmd:check -pl app -am`, después del merge con `develop` (#297) | PMD encontró `AvoidFieldNameMatchingMethodName` en `InferenceProviderUnavailableException` (el campo `reason` se llamaba igual que su método): la corrida parcial de `verify` no había llegado a esa clase. Se renombró el campo a `waitReason` y quedó con 0 violaciones de Checkstyle y PMD. Antes del renombre, 111 tests focalizados en verde; después, los 37 de `InferenceUseCasesTest`, `GatewayPracticalGraderModelTest` y `PracticalInferenceIT` |
| QA manual local: jar de la rama, Postgres en Docker y mock OpenAI compatible con 429 programable | Ver la tabla siguiente |

QA manual (2026-10-23). Cada pedido se validó con una query en la base:

| Escenario | Resultado |
|---|---|
| Camino feliz | 202 → COMPLETED, `CHARGED`, reserva `SETTLED`, `ai_call_log` OK |
| Otra función abre el breaker `openai-compatible` (2 × 429 + `BREAKER_OPEN`) | La inferencia práctica queda COMPLETED; ningún `BREAKER_OPEN` en `practical_grader` |
| 429 en la llamada propia | `WAITING/MODEL_UNAVAILABLE`, `NOT_CHARGED`, reserva `RELEASED`. Con el proveedor recuperado se reintenta sola (~18 s, lease de 20 s) y termina COMPLETED/`SETTLED` con el mismo id |
| Breaker propio abierto | Las operaciones nuevas no se despachan (`dispatched_at` nulo, sin llamada al proveedor). OPEN → HALF_OPEN → CLOSED en 18 s con la prueba del propio evaluador; las 8 terminan COMPLETED |
| HTTP 400 del proveedor | Sigue FAILED/`PROVIDER_ERROR`, `NOT_CHARGED`, reserva `RELEASED` |
| Validación | 400 `validation_error` (Idempotency-Key distinta), 409 `evaluator_disabled`, 401 sin scope, 422 `idempotency_key_reused`; ninguno deja fila |

Hallazgo fuera de alcance: `POST /admin/provider-credentials/{id}/deployments` sin `slot` responde 500
(NPE en `CreateDeployment.slot()`) en vez de 400.
