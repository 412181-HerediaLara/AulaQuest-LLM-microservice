# G03 Corrector: cuota propia del juez (H02 · T5) — 2026-10-18

Registro del «PR A» de LLM-EP12-H02 (corrector de preguntas abiertas para Tema 04, camino con IA). No
agrega migraciones, no cambia OpenAPI ni AsyncAPI y no agrega dependencias.

## 1. Cuota propia del juez (T5)

**Regla anterior:** el juez del corrector invocaba por el AI Gateway como función `EVALUATOR` y gastaba
del mismo presupuesto diario que el evaluador del uso de IA (`GatewayBudget`, 2000 llamadas y USD 20
por día UTC). Un pico de correcciones podía dejar sin presupuesto al evaluador, y al revés.

**Regla vigente** (decisión del usuario: presupuesto propio), con el mismo mecanismo que la moderación
social (MOD-H08):

| Tema | Regla vigente |
|---|---|
| Función del gateway | `ModelFunction.OPEN_ANSWER_GRADER`. El juez la usa en su `Target`, así que presupuesto, registro (`ai_call_log.function_key`) y alertas van por ella. |
| Modelo | El mismo que antes: el asignado a `evaluator` (global o del curso, ADR-027). El pedido al proveedor sigue saliendo como `EVALUATOR`. `OPEN_ANSWER_GRADER` no es asignable (`assignable() == false`), así que no entra en `function_model_config` ni en sus CHECK. |
| Límite diario | Por defecto 2000 llamadas y USD 5, configurable con `llm.gateway.budget.limits.open-answer-grader` (`LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_CALLS`, `LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_COST_USD`). Valores provisorios: ajustarlos con el volumen real. |
| Agotado | El gateway corta antes de llamar al proveedor (`BUDGET_EXCEEDED` en el registro). El juez lo informa como `AiCorrectionUnavailableException` y el corrector cae al resultado sin IA con `needs_review: true`, igual que ante una caída del proveedor. El evaluador conserva su presupuesto. |
| Reinicio | `GatewayBudgetRestorer` reconstruye el contador del día desde `ai_call_log`, como el de cualquier otra función. |
| Uso administrativo | `GET /admin/gateway/usage` suma una fila `OPEN_ANSWER_GRADER` en `budgets` (el esquema ya admite cualquier `function`: no cambia el contrato). |

**Qué no cambia (a propósito):**

- **Embeddings:** la similitud sigue en el presupuesto de la función `embedding`, compartido con el RAG.
  Moverla exigía cambiar `EmbeddingInvocationService`, que usan el RAG y el tutor. Queda reportado.
- **Breaker y costo:** el juez conserva la clave de proveedor de su despliegue, así que el precio por modelo
  (`ai_model_price`) y el registro por proveedor siguen exactos. La moderación usa claves propias porque sus
  proveedores no tienen despliegue; acá una clave inventada perdería el precio del modelo. El breaker del juez
  ya era distinto del evaluador cuando el despliegue tiene credencial (el evaluador lo arma con `credentialId`,
  el juez no); que el juez también lo use queda como mejora aparte.
- **Política versionada del evaluador:** `llm.gateway.budget.evaluator.*` siembra `gateway_budget_policies` para
  las reservas de calibración y no intervenía en el juez. No se toca.

## 2. Evidencia de prueba

- `GatewayOpenAnswerJudgeTest`: el juez cuenta en `OPEN_ANSWER_GRADER` y no en `EVALUATOR`, con el pedido al
  proveedor todavía como `EVALUATOR`; con su presupuesto agotado no llama al proveedor y el evaluador sigue
  disponible.
- `GatewayBudgetFunctionsTest`, `GatewayBudgetPropertiesTest`, `ModelFunctionAssignableTest`: contador propio,
  límite leído del `application.yml` y función no asignable.
- `OpenAnswerGraderQuotaIT`, contra PostgreSQL real con el juez real y el modelo fake del evaluador: la llamada
  del juez queda en `ai_call_log` como `OPEN_ANSWER_GRADER` con el dominio del corrector; con el presupuesto
  agotado la respuesta es `NO_AI` con `needs_review: true`, queda una fila `BUDGET_EXCEEDED` y el contador del
  evaluador no se mueve.

Los resultados del gate completo se informan en la entrega, no en este documento.
