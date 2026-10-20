# G03 Corrector: los embeddings cuentan en el presupuesto del corrector (#240) — 2026-10-19

Registro del issue #240, seguimiento del PR #232 (LLM-EP12-H02 · T5). No agrega migraciones, no cambia
OpenAPI ni AsyncAPI y no agrega dependencias.

## 1. Qué cambió

**Regla anterior:** desde la T5, el juez del corrector de preguntas abiertas gastaba del presupuesto propio
`OPEN_ANSWER_GRADER`, pero las dos llamadas de embeddings de cada corrección (consulta y lote, en
`EmbeddingOpenAnswerSimilarity`) seguían en el presupuesto de la función `EMBEDDING`, compartido con el RAG.
Un pico de correcciones podía agotar ese presupuesto (10 000 llamadas por día) y frenar la indexación y la
búsqueda del RAG y el material del tutor, y al revés.

**Regla vigente** (decisión del usuario: un solo presupuesto para el corrector):

| Tema | Regla vigente |
|---|---|
| Presupuesto | Todo el camino con IA del corrector, embeddings y juez, cuenta en `OPEN_ANSWER_GRADER`. Agotado, no se vectoriza ni se juzga y la corrección sale sin IA con `needs_review: true`. |
| Modelo | Sin cambios: los embeddings usan el modelo asignado a `embedding` (global o del curso) y el juez el de `evaluator`. |
| Límite diario | Sube de 2000 a **6000 llamadas** (`LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_CALLS`). Cada corrección con IA hace hasta 3 llamadas, así que 6000 conservan la capacidad de la T5: unas 2000 correcciones que llegan al juez. El tope de costo sigue en USD 5. |
| Gateway | `EmbeddingInvocationService` recibe la función de presupuesto solo en las sobrecargas con plazo, que usa únicamente el corrector. Las firmas del RAG, el agente, el benchmark y el tutor no cambian y siguen contando en `EMBEDDING`. |
| Registro | Las llamadas de embeddings del corrector quedan en `ai_call_log` con `function_key = OPEN_ANSWER_GRADER` (antes `EMBEDDING`) y el mismo dominio, `open_answer_grader`. La bolsa del curso (L7) suma por dominio, así que no cambia. `GET /admin/gateway/usage` muestra esas llamadas bajo `OPEN_ANSWER_GRADER`. |
| Precio | Sin cambios: el costo sale del proveedor y el modelo del despliegue de `embedding`. |

## 2. Evidencia de prueba

- `EmbeddingInvocationServiceTest`: quien llama elige el presupuesto y las firmas del RAG siguen en
  `EMBEDDING`; con el presupuesto del corrector agotado no se llama al adaptador y el del RAG no se toca.
- `EmbeddingOpenAnswerSimilarityTest`: con el servicio y el Gateway reales, la llamada queda registrada como
  `OPEN_ANSWER_GRADER`.
- `GatewayBudgetPropertiesTest`: el `application.yml` declara 6000 llamadas para `open-answer-grader`.
- `OpenAnswerEmbeddingBudgetIT`, contra PostgreSQL real con embeddings por el proveedor fake: la consulta y
  el lote quedan como `OPEN_ANSWER_GRADER` y el contador de `EMBEDDING` no se mueve; con el presupuesto del
  corrector agotado sale `NO_AI` con una fila `BUDGET_EXCEEDED` y sin juez; con el del RAG agotado, el
  corrector sigue con IA y el RAG sigue cortado.
- `OpenAnswerCorrectionBudgetIT` (L7): la llamada del corrector se registra con `OPEN_ANSWER_GRADER`.

Los resultados del gate completo se informan en la entrega, no en este documento.
