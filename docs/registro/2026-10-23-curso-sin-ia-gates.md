# Curso sin IA: gates del copiloto, RAG con UNKNOWN y moderación (2026-10-23)

**Fecha:** 2026-10-23 · **Problema:** `prob-curso-sin-ia-gates` · **Feature:**
`fix/curso-sin-ia-gates` · **Contratos:** aditivo (OpenAPI 4.16.0 → 4.17.0) ·
**Migraciones:** ninguna

## 1. Motivo

La QA del 2026-10-23 encontró un curso con `ai_enabled=false` que igual consumió
`openai/gpt-oss-120b`. Dos causas independientes: variables de demo que forzaban
`AI_ENABLED` y el copiloto de authoring, que no consultaba la guarda al admitir ni al
ejecutar. Además, con la configuración corregida, `UNKNOWN` bloqueaba el RAG incluso
con embeddings ONNX locales, contra la regla «RAG siempre».

## 2. Cambios

1. **Copiloto de authoring:** `AuthoringRequestService` llama a
   `requireAi(..., AUTHORING)` al admitir y no crea fila si el curso no tiene IA.
   `AuthoringChangeSetProducer` revalida antes de invocar al modelo y falla con
   `AI_DISABLED` no reintentable, para cubrir un curso deshabilitado mientras el
   pedido esperaba en la cola.
2. **RAG con `UNKNOWN`:** `CourseAiGuard.ragAccess` mantiene primero el camino
   `AI_ENABLED` (que el embedding sea local no apaga la generación de un curso con
   IA) y luego permite `IN_PROCESS` con `onnx-local`, sea `NO_AI` o `UNKNOWN`. Con
   embeddings externos, `UNKNOWN` sigue fail-closed.
3. **Moderación:** `CourseAiGuard.modeOf` expone el modo resuelto. `NO_AI` y
   `UNKNOWN` deciden determinista, pero `moderation_decisions.degradation_reason`
   queda como `NO_AI` o `UNKNOWN` respectivamente (la columna ya existía, V34).
4. **Agente:** `GET /courses/{courseId}/agent` suma `effective` y `reason`; la
   preferencia guardada (`enabled`) no cambia y un curso sin IA reporta
   `effective=false`.
5. **Despliegue:** `compose.server.yaml` deja de reenviar `LLM_DEMO_FORCE_AI_COHORTS`,
   `LLM_GENERATOR_DEMO_MATERIAL_PATH`, `LLM_GENERATOR_DEMO_MATERIAL_ALL_COHORTS` y el
   montaje del material de demo. Además se elimina del código el soporte de
   `llm.demo.force-ai-cohorts`: `CourseAiModeService` siempre lee `ai_enabled` de
   Courses y `CourseAiGuard` ya no tiene un atajo de calibración por demo. Un demo
   con sobreescrituras va en un entorno efímero con TTL y presupuesto acotado.

## 3. Correo de abiertas (Cambio D)

`OpenAnswerCorrection` ya no invoca proveedor con `NO_AI`/`UNKNOWN`:
`AiCorrectionRefiner` exige `modeOf(...).allowsAiSpend()` y la red del AI Gateway
revalida la atribución. Se mantiene el camino determinista con `needs_review`, sin
agregar un 409 que rompería el diseño del corrector.

## 4. Evidencia

- `CourseAiGuardTest`, `CourseAiGuardRagTest`, `RagChatServiceAiDisabledTest`.
- `AuthoringRequestServiceTest`, `AuthoringChangeSetProducerTest`,
  `AuthoringCourseAiGateIT` (Postgres: 409 sin fila).
- `ModerationCandidateDecisionServiceTest`,
  `ModerationDecisionRepositoryIT` (Postgres: `degradation_reason` persistido).
- `CourseAgentControllerTest`.

## 5. Pendiente

- Métrica `llm.guard.decision{mode, capability, decision}` y alerta por `UNKNOWN`
  sostenido (observabilidad del SDD §8).
- Mover la suite E2E a un entorno propio y cerrar las variables restantes en el `.env`
  de los servidores compartidos (C4 y C1–C3 a nivel despliegue).
