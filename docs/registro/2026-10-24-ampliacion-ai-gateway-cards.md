# Ampliación del AI Gateway: funciones nuevas, cards y Gemini

Fecha: 2026-10-24. Rama: `feature/ampliar-ai-gateway`. OpenAPI: 4.18.0 (aditivo).
Migración: `V182__agent_and_generator_course_functions.sql`.

## Decisión anterior

El evaluador de tutor, el corrector de abiertas, el evaluador de prácticos, el generador
de teóricos y el copiloto de autoría ya pasaban por el `GatewayExecutor`. El generador de
teóricos solo se podía asignar globalmente y el `@agente` no tenía función propia: usaba
`TUTOR`. El adapter Gemini existía, pero su catálogo era fijo, declaraba capacidades que no
implementaba y no tenía cobertura de chat.

## Regla vigente

- `ModelFunction.AGENT` es una función nueva, global y por curso. Sin fila propia hereda
  `TUTOR` (modelo, presupuesto, breaker y cadena); con fila propia usa `AGENT` (deployment
  único, presupuesto y breaker propios). El dominio de consumo sigue siendo `agent`.
- `GENERATOR` se puede asignar por curso. Si el curso elige un modelo, no cae a respaldos
  globales.
- Solo `TUTOR` (2) y `SOCIAL_MODERATION` global (1) admiten respaldos. Las demás funciones
  nuevas, 0; el backend lo expone en la metadata de `ModelFunction`.
- Las respuestas de asignación suman `inherited_from` (`TUTOR` cuando el agente hereda) y
  `DELETE /model-assignments/agent` vuelve a la herencia.
- Gemini: allowlist configurable (`llm.providers.gemini.allowed-models`), se filtran las
  partes con `thought: true`, un bloqueo o una respuesta sin texto falla con
  `CONTENT_BLOCKED`/`EMPTY_RESPONSE`, y las capacidades declaran `streaming=false` y
  `structuredJson=false` porque no están implementados.
- La migración solo agrega `agent` y `generator` a los CHECK; no crea filas ni cambia datos.

## Consecuencias

- `ai_call_log.function_key` es `tutor` mientras el agente hereda y `agent` con override. El
  dominio sigue siendo `agent`; los reportes por función se separan desde esta versión.
- El presupuesto del agente heredando es el del Tutor; con override usa
  `llm.gateway.budget.limits.agent` (2000 llamadas / USD 5 por defecto).
- `CourseAiSetupInput` y `POST /courses/{courseId}/ai-setup` quedan marcados como deprecados:
  el contrato vigente son las rutas de `model-assignments`.
- Gemini no tiene precio cargado: `cost_usd` queda `NULL` hasta que el dueño del costo
  confirme la tarifa en `scripts/sql/ai-model-price-verificados.sql`.

## Evidencia

Pendiente de la corrida completa de `./mvnw verify` y `jacoco:report` de este incremento.
