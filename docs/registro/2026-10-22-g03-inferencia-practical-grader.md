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
