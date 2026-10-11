# 08 — Registro persistente de consumo de IA (Fase 1, HU N)

> Cada llamada que pasa por el AI Gateway deja una fila en `llm.ai_call_log` con su costo exacto.
> Es la base de las consultas de consumo y del reparto de dinero de la Fase 1 (informativa: no corta
> ningún uso). Contrato de las pantallas, propuesto:
> [`tema-12-consumo-ia-pantallas.md`](../contracts/equipos/tema-12-consumo-ia-pantallas.md).

## Qué se guarda

Migración `V82__ai_call_log_and_model_price.sql`. Solo metadatos de la llamada; **nunca** el texto del
pedido, de la respuesta, soluciones ni credenciales.

| Columna | Obligatoria | Nota |
|---|---|---|
| `occurred_at` | Sí | Fin de la llamada, UTC |
| `function_key` | Sí | `TUTOR`, `EVALUATOR`, `MODERATOR`, `GENERATOR`, `EMBEDDING` |
| `provider`, `model` | Sí | `unknown` si no se conocen |
| `domain` | Sí | Lista cerrada; por defecto `unattributed` |
| `course_cohort_id`, `user_id` | No | Sin curso la llamada se muestra como `PLATFORM` en las consultas |
| `course_ai_enabled` | No | Solo con curso; lo resuelve `CourseAiEnabledPort` (hoy una propiedad global, ver abajo) |
| `input_tokens`, `output_tokens` | Sí | Los del proveedor; estimados (caracteres / 4) si no los informa |
| `cost_usd` | Sí | `NUMERIC(16,8)`, `0` en llamadas que no terminaron `OK` |
| `latency_ms`, `outcome`, `attempts` | Sí | `outcome` es el de `GatewayUsageLog.Outcome` |
| `request_id`, `traceparent` | No | Del MDC; `request_id` se corta a 128 caracteres |

El usuario es dato personal. La retención propuesta es de 13 meses de detalle; está pendiente de
confirmar por el responsable de datos y **todavía no hay un proceso que borre filas vencidas**.

## Índices

| Índice | Tabla | Columnas | Para qué |
|---|---|---|---|
| `ai_call_log_time_idx` | `ai_call_log` | `occurred_at` | Consumo por día, semana y mes |
| `ai_call_log_course_time_idx` | `ai_call_log` | `course_cohort_id, occurred_at` | Consumo por curso en un rango |
| `ai_call_log_domain_time_idx` | `ai_call_log` | `domain, occurred_at` | Consumo por dominio en un rango |
| `uq_ai_model_price_current` | `ai_model_price` | `provider, model, effective_from` | Un solo precio por modelo y vigencia |

## Dominios

`tutor`, `agent`, `personalized_challenge`, `evaluator`, `rag`, `moderation`, `generator`,
`open_answer_grader`, `platform` y `unattributed`. Un valor fuera de la lista falla con
`IllegalArgumentException` en `AiCallDomain.parse` y la base lo rechaza con un `CHECK`.

## Cómo informa una función su dominio, curso y usuario

`GatewayExecutor.Spec` tiene un cuarto componente opcional, `AiCallAttribution(domain, courseCohortId,
userId)`. El constructor de tres argumentos sigue funcionando y equivale a `AiCallAttribution.NONE`,
así que quien todavía no lo informa no se rompe.

Quien invoca abre un alcance alrededor de su llamada y el servicio de modelos lo lee al armar el `Spec`:

```java
var result = AiCallScope.with(
    new AiCallAttribution(AiCallDomain.TUTOR, courseCohortId, learnerId),
    () -> modelInvocationService.invokeWithActor(...));
```

El alcance vale solo en el hilo que lo abre y se cierra siempre. `AiCallAttribution.lenient` acepta ids
como texto y deja vacío el que no sea UUID.

| Función | Dominio | Dónde se informa | Estado |
|---|---|---|---|
| Tutor y su clasificador de intención | `tutor` | `TutorInteractionService`, todo el turno | Atribuye curso y alumno |
| Agente | `agent` | `AgentMentionService`, la llamada al modelo | Atribuye curso; el alumno solo si su id es UUID |
| Evaluador de intentos | `evaluator` | `AttemptEvaluationService.invokeModel` | Atribuye curso y alumno |
| Generador | `generator` | `QuestionDraftProducer` y `DraftReviewService` (regeneración) | Atribuye curso y docente |
| RAG | `rag` | — | Propuesta al dueño: [propuesta-atribucion-consumo-rag.md](../contracts/equipos/propuesta-atribucion-consumo-rag.md) |
| Moderación del chat | `moderation` | — | No pasa por el Gateway hoy: no hay llamada que atribuir |
| Corrector de abiertas | `open_answer_grader` | — | No hay código en el servicio todavía |
| Calibración y evaluación en sombra | — | — | Sin curso: quedan `unattributed` |

La llamada de TUTOR que hace el agente conserva su función (`TUTOR`) y se atribuye al dominio `agent`:
la función y el dominio son cosas distintas.

## Costo exacto

`AiCallCostCalculator` calcula con `BigDecimal` y 8 decimales:

1. Si existe un precio vigente en `llm.ai_model_price` para `(provider, model)`:
   `entrada/1000 × usd_per_1k_input + salida/1000 × usd_per_1k_output`. Se cachea 60 segundos.
2. Si no, el precio por proveedor de `llm.gateway.pricing.usd-per-1k-tokens` aplicado al total de
   tokens (comportamiento previo).
3. Si tampoco hay, el costo es `0`.

Si la base no responde al leer precios, usa el último precio conocido o el de la configuración.

Cargar o cambiar un precio no requiere desplegar; es una fila nueva con su vigencia:

```sql
INSERT INTO llm.ai_model_price (provider, model, usd_per_1k_input, usd_per_1k_output, effective_from)
VALUES ('openai-compatible', 'gpt-oss-120b', 0.000150, 0.000600, now());
```

Rige el precio con `effective_from` más reciente que no sea futuro. Tabla vacía: nada cambia.

## Contadores del presupuesto diario

`GatewayBudget` sigue siendo el que corta por tope diario. Al arrancar, `GatewayBudgetRestorer`
reconstruye sus contadores del día UTC con las llamadas `OK` de `ai_call_log`, para que un reinicio no
los ponga en cero. Si la base no responde, el servicio arranca igual con los contadores en cero.

## Dato "el curso usa IA"

`GatewayUsageLog` pregunta a `CourseAiEnabledPort.findAiEnabled(courseCohortId)`. Responde
`GatewayCourseAiEnabledClient`, que lee `ai_enabled` de la cohorte en Courses por el Gateway
(`GET /api/course/course-cohorts/{id}`, scope `course.cohorts.read`) con una caché de 60 s (historia
ref 7692). La propiedad global `llm.consumption.course-ai-enabled` ya no existe.

Si el dato se desconoce (Courses no responde o devuelve 403), la fila se registra con
`course_ai_enabled = true` a propósito: es solo la etiqueta del registro y evita ocultar consumo real
en los reportes. No decide el camino de ejecución; para eso `CourseAiModePort` resuelve «sin dato»
como `UNKNOWN`, que no habilita gasto.

## Limitaciones conocidas

- La fila se escribe en un hilo propio (`AiCallLogWriter`) con una cola acotada: si la base se degrada
  la llamada de IA no espera. Con la cola llena (`llm.consumption.queue-capacity`, 1000 por defecto)
  se descarta la fila y queda un warning, y las filas en cola se pierden si el proceso muere. Para
  escribir en el mismo hilo (pruebas) se usa `llm.consumption.async-persist=false`.
- Los contadores del presupuesto se reconstruyen con las filas `OK` y con las que tienen costo
  mayor a cero. Un `TIMEOUT` de TUTOR que descontó del presupuesto pero con precio `0` (proveedor sin
  precio configurado) no se reconstruye.
- Los contadores son solo del día UTC, que es lo que corta. Los totales del mes son una consulta
  sobre esta tabla y llegan en la etapa 3.
- No hay endpoint de consulta sobre esta tabla: llegan en la etapa 3, con cambio de OpenAPI aprobado.
- Los precios de la tabla no tienen API de administración: se cargan por SQL.
- No hay un proceso que borre las filas vencidas por la retención.
