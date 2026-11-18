# Inferencia para Desafíos Prácticos: endpoint, operaciones, bolsa propia y worker

> **Reemplazado en parte el 2026-10-23** por
> [`2026-10-23-g03-evaluador-practicos-breaker-propio.md`](2026-10-23-g03-evaluador-practicos-breaker-propio.md):
> `PRACTICAL_GRADER` tiene breaker propio, y una falla sin generación (breaker propio abierto, 429 sin cuota
> agotada, tope diario) vuelve de `DISPATCHED` a `WAITING` en vez de cerrar `FAILED/PROVIDER_ERROR`. El punto 4
> («cualquier otra falla es un rechazo sin cobro») se conserva como decisión anterior.

Fecha: 2026-10-22. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/llm-inferencias-endpoint` (desde `develop` 50c1fb864, con el PR #267 ya integrado).
Contrato: borrador `llm-service-v1-inferencias.openapi.yaml` 0.2.0, acordado con Desafíos Prácticos (Tema 05).

## Decisión anterior

- El núcleo de inferencia (`domain/inference`, `application/inference`) existía sin endpoint, tabla ni beans.
- Su pedido tenía dos textos (`instructions` e `input`); el contrato 0.2.0 recibe mensajes ya armados con
  cotas de ejecución y devuelve modelo, uso y `finish_reason`.
- `PRACTICAL_GRADER` era asignable, pero nadie la invocaba.

## Motivo

Practical confirmó ruta, scope `llm.inference.invoke`, `X-Service-Id: practical-challenge-service`,
`purpose: PRACTICAL_GRADER`, garantías, subconjunto de JSON Schema y retención. Le faltaba a quién llamar.

## Regla vigente

1. **Endpoint** `POST /api/llm/v1/courses/{course_cohort_id}/inferences`, `GET .../{inference_id}` y
   `POST .../{inference_id}/cancellation`, como el contrato 0.2.0.
   - La operación se guarda antes de despachar: `202`, o `200` si el cuerpo es idéntico.
   - `request_sha256` se calcula sobre los bytes exactos del cuerpo. Otro cuerpo con el mismo id da
     `422 idempotency_key_reused`.
   - Los rechazos (`evaluator_disabled`, `ai_disabled`, `course_mode_unavailable`, `model_unavailable`,
     `budget_exhausted`) no dejan estado y se pueden reenviar con el mismo id.
   - Los errores son RFC 7807 y llevan `error` y `request_id`.
2. **Tabla `inference_operations` (V176).**
   - La clave es servicio llamador + curso + `inference_id`.
   - Cada transición es un compare-and-set por estado, y el worker toma filas con `SKIP LOCKED`.
   - El pedido se borra al llegar a un estado terminal.
   - La salida se purga a los 30 días más el plazo de corrección (configurable; hoy `P0D`, hasta que Practical
     lo informe). La marca de idempotencia dura 1 año.
3. **Bolsa propia del práctico (V177).** Las reservas viven en `inference_budget_reservations`, con un tope por
   curso en una ventana (`llm.inference.practical.budget.*`).
   - Reserva al aceptar y libera sin cobro.
   - Liquida con el costo real.
   - Mientras el gasto sea `UNCERTAIN`, mantiene la reserva.
   - El consumo se atribuye al dominio `practical_grader` de `ai_call_log`, separado del evaluador del tutor.
4. **Modelo.** `PRACTICAL_GRADER` pasa por `GatewayExecutor` sin reintentos, para no cobrar dos veces.
   - Un timeout queda `OUTCOME_UNKNOWN`; cualquier otra falla es un rechazo sin cobro.
   - `execution.max_output_tokens` acota la generación: se envía al proveedor el menor entre lo pedido y
     `llm.evaluation.max-output-tokens`. El proveedor no informa `finish_reason`: una salida que llega a ese
     tope se marca `OUTPUT_TRUNCATED`.
   - El proveedor no permite consultar una llamada por id: lo incierto queda `OUTCOME_UNKNOWN`, con la reserva
     tomada, hasta que Practical regenere con otro id o venza la marca de idempotencia.
5. **Worker.**
   - Ejecuta lo aceptado y lo que espera.
   - Pasa a `OUTCOME_UNKNOWN` un `DISPATCHED` cuyo plazo venció (proceso caído), sin reenviarlo.
   - Propaga `request_id` y `traceparent` guardados con la operación a cada llamada al proveedor.
   - Purga por retención; un `OUTCOME_UNKNOWN` se descarta (con su reserva) al vencer la marca de idempotencia.
6. **Todo apagado por defecto:** `llm.inference.practical.enabled=false`; apagado responde 404 y no hay beans.

## Contratos y base de datos

- **Migraciones aprobadas por Lucas el 22/10:**
  - V176: `inference_operations`.
  - V177: CHECK de `ai_call_log.domain` con `practical_grader`, más `inference_budget_reservations`.
- **`llm-service.openapi.yaml` 4.7.0 (aditivo, aprobado):** las tres rutas y los esquemas `Inference*`.
- **Sin cambios** en el AsyncAPI ni en `ATTEMPT_CLOSED`. El borrador 0.2.0 de `wt-inferencias-openapi` no
  cambió.

## Evidencia de prueba

| Comando | Resultado |
|---|---|
| `git diff --check origin/develop...HEAD` | ok |
| `./mvnw clean compile checkstyle:check pmd:check -pl app -am` | BUILD SUCCESS: 0 violaciones de Checkstyle y PMD en todos los módulos |
| Unitarios focalizados (`Inference*Test`, `PracticalInference*Test`, `GatewayPracticalGraderModelTest`, `OutputSchemaTest`, `SchemaPatternsTest`, `FakeProvider*Test`) | 52 tests: 50 ok y 2 fallas de los tests nuevos (mapper sin `non_null` y un stub de Mockito); corregidos, las 2 clases 8/8 |
| Contrato (`OpenApiContractTest`, `ContractCoherenceTest`, `SnakeCaseHttpContractTest`, `ContractSnakeCaseTest`, `InteriorStaysCamelCaseTest`) | 8/8 |
| IT `PracticalInferenceIT` | 9/9 (Postgres real y proveedor fake por el AI Gateway) |
| IT `PracticalInferenceDisabledIT` | 1/1 |
| IT `GatewayEconomicUpgradeIT` (upgrade hasta V177) | 9/9 |
| `./mvnw verify` completo, JaCoCo y `javadoc:javadoc` | **No se corrieron**: Lucas pidió cortar el `verify` y que lo corra un compañero. Tampoco se corrió la suite unitaria completa. |

## Corrector resiliente de prácticos (2026-11-17, tpi-llm#513)

Complementa las reglas de arriba; no las reemplaza. Contrato: `llm-service.openapi.yaml` 4.103.0. Migraciones V288,
V289 y V290. **Todo lo nuevo se configura con propiedades cuyo valor por defecto es el comportamiento de antes**: un
despliegue sin variables nuevas no cambia nada, y los valores de producción se fijan en el entorno del servicio.

1. **Tope de salida propio y plazo acotado.**
   - `PRACTICAL_GRADER` tiene su tope de salida (`llm.inference.practical.max-output-tokens`), aparte del evaluador.
     Sin configurar vale lo mismo que `llm.evaluation.max-output-tokens` (2048). El razonamiento del modelo se
     descuenta de ese tope.
   - El `timeout_ms` pedido se acota a `llm.inference.practical.max-timeout`.
2. **Muestreo opcional.** `llm.inference.practical.temperature`, `.seed` y `.reasoning-effort` (`low`, `medium` o
   `high`) están vacíos por defecto: vacío significa que no se manda nada y el proveedor usa los suyos. Un valor
   inválido impide arrancar. Solo lo recibe `PRACTICAL_GRADER`; un modelo sin soporte de temperatura no la recibe.
3. **Valores de producción por variable de entorno** (no son valores por defecto del código):

   | Variable | Valor de producción |
   |---|---|
   | `LLM_INFERENCE_PRACTICAL_MAX_OUTPUT_TOKENS` | `16384` |
   | `LLM_INFERENCE_PRACTICAL_TEMPERATURE` | `0.1` |
   | `LLM_INFERENCE_PRACTICAL_SEED` | `7` |
   | `LLM_INFERENCE_PRACTICAL_REASONING_EFFORT` | `low` |
   | `LLM_INFERENCE_PRACTICAL_BUDGET_COURSE_CAP_USD` | `50` (por defecto 5) |
   | `LLM_GATEWAY_PRACTICAL_GRADER_MAX_COST_USD` | `100` (por defecto 20); las llamadas por día quedan en 2000 |

   El tope diario de la función tenía antes de este cambio 2000 llamadas y 20 USD por día
   (`GatewayBudget`, constantes por defecto); esos siguen siendo los valores por defecto.
4. **Ruta personal sin fila de política.** Si la organización no tiene política para `PRACTICAL_GRADER`, la key del
   docente activada en el curso sirve primero igual; si falla o no hay ninguna activada, corrige la organización.
   Si ninguna key puede corregir ahora, la operación cierra `FAILED` con `AI_UNAVAILABLE` en vez de quedar
   `DISPATCHED`.
5. **Modelos admitidos para corregir.**
   - El ADMIN lee y reemplaza la lista de la organización con `GET` y `PUT /admin/practical-grader-models`.
   - El docente la lee con `GET /courses/{courseId}/practical-grader-models`, con el mismo acceso que
     `GET /courses/{courseId}/personal-keys` (permiso `llm.personal-key.read`, docente activo del curso o ADMIN de la
     organización; un curso de otra organización responde igual que esa ruta).
   - Lista vacía admite cualquier modelo de chat. Con lista, activar un modelo fuera de ella responde 422
     `model_not_allowed_for_grading`; una activación que quedó afuera no se usa y corrige la organización
     (`TEACHER_KEY_NOT_ALLOWED`).
6. **Tope del curso editable.** `GET`, `PUT` y `DELETE /admin/courses/{courseId}/practical-grader-budget` leen,
   fijan y quitan el tope (`cap_usd`) y la ventana (`window_days`) de un curso; sin fila rige el valor por defecto.
   La fila se lee dentro de la organización dueña del curso: una fila guardada bajo otra organización se ignora.
7. **`BUDGET_EXHAUSTED` sin espera.** Si al ejecutar no queda presupuesto (tope del curso o tope diario), la
   operación cierra `FAILED` con `BUDGET_EXHAUSTED`; el alta sigue respondiendo 503 `budget_exhausted`. Una ruta
   con la key del docente no reserva ni la frena ningún tope. `POST .../cancellation` también cancela una operación
   `OUTCOME_UNKNOWN` y libera su reserva.
8. **El respaldo cuenta en el curso.** La ruta personal no reserva, pero si la key del docente falló y corrigió la
   organización, ese gasto se anota después contra el tope del curso (`InferenceBudgetPort.record`, estado
   `SETTLED`). Anotarlo nunca falla ni demora la corrección, aunque pase el tope; la próxima reserva del curso lo ve.
9. **Credencial en el recibo.** `InferenceOperation.credential = {scope, fallback_reason?}` (V290) dice qué key
   corrigió: `PERSONAL` es la del docente; `ORGANIZATION` es la de la organización.
   - `TEACHER_KEY_REJECTED`, `TEACHER_KEY_UNAVAILABLE`, `TEACHER_KEY_SUSPENDED` y `TEACHER_KEY_NOT_ALLOWED` son
     respaldos reales: había una key del docente activada y no corrigió.
   - **`NO_TEACHER_KEY` = «ninguna key del docente activada», no es una falla:** el curso no tiene key del docente
     para corregir y la organización corrige como siempre. Practical no lo cuenta como respaldo y la pantalla
     muestra la línea común de «key de la organización».
10. **OpenCode.** Con host `opencode.ai`, el adaptador compatible con OpenAI manda `reasoning_effort` a cualquier
    modelo, no solo a `gpt-oss`. **Esto alcanza a toda función que lo fije, incluido el clasificador (`MODERATOR`,
    esfuerzo `low`)**, no solo al corrector de prácticos. Otros hosts conservan la regla anterior.
11. **`User-Agent`.** Toda llamada del adaptador compatible con OpenAI (cualquier host) lleva ahora
    `User-Agent: tpi-llm/1.0`. No cambia el cuerpo ni la autenticación.

Evidencia: `PracticalGraderDefaultsTest` (`withoutThePracticalCapItKeepsTheEvaluationCap`,
`blankSamplingKeepsTheProviderDefaults`, `theDefaultsReproduceTodaysBudget`), `GatewayBudgetPropertiesTest`,
`CoursePracticalGraderModelsControllerTest`, `ExecuteInferenceFallbackChargeTest` y `CoursePracticalGraderBudgetIT`.
