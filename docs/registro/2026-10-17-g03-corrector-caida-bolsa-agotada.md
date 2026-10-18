# G03 Corrector: L7, caer al camino sin IA cuando la bolsa del curso se agota — 2026-10-17

Registro de la historia L7 (plan «HU L7», Fase 2) del corrector de preguntas abiertas para Tema 04. Con la
bolsa de IA del curso gastada, el corrector no llama a ningún modelo y la respuesta sale por el camino sin
IA, con `needs_review: true`. No agrega migraciones, no cambia OpenAPI ni AsyncAPI y no agrega
dependencias.

## 1. Qué cambió

| Tema | Regla vigente |
|---|---|
| Dónde corta | `AiCorrectionRefiner.refine`, antes de la similitud y del juez, consulta su propia instancia de `CourseBudgetGate` (US #7901, sin cambios). Va última en la cadena de condiciones: un curso sin IA, sin dato de modo, una respuesta sospechosa o ya resuelta no suman el consumo del curso. |
| Qué recibe Tema 04 | `correction_path: NO_AI` y `needs_review: true`, con el `review_reason` de las reglas. Es indistinguible de un curso sin IA, a propósito: el aviso no revela saldos. |
| Interruptor | Propio del corrector, `llm.open-answer.ai.course-budget.enabled` (`LLM_OPEN_ANSWER_AI_COURSE_BUDGET_ENABLED`), apagado por defecto. El del evaluador (`llm.consumption.course-budget.enabled`) no cambia ni lo afecta: se encienden función por función. |
| Fallo al consultar la bolsa | Igual que en el evaluador: no corta y se usa IA, con un `WARN`. La respuesta igual nunca se da por buena sin el docente salvo con el juez seguro (H02). |
| Toda salida sin IA va al docente | `OpenAnswerCorrectionResult` rechaza `correction_path: NO_AI` con `needs_review: false` (CA3). Hoy ya se cumplía; ahora es una invariante. |
| Descuento y registro (CA2) | No hay un descuento aparte: lo gastado es la suma de `llm.ai_call_log`. **Corregido:** las llamadas de embeddings del corrector quedaban como `unattributed` y sin curso, así que no contaban para la bolsa. `EmbeddingInvocationService` suma `embed` y `embedBatch` con atribución explícita, y `EmbeddingOpenAnswerSimilarity` pasa la del alcance (`open_answer_grader` y el curso). Las llamadas sin atribución siguen igual. |
| Aviso al alumno (L7.1) | Propuesta de texto en la regla 7 de la sección 7 del [contrato con Tema 04](../contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md), punto abierto A4. A confirmar con Tema 04. |

## 2. Qué no cubre (a propósito)

- **Otros embeddings sin atribuir:** el RAG y el tutor siguen llamando a `embed`/`embedBatch` sin atribución,
  así que sus embeddings quedan como `unattributed` y no cuentan para la bolsa del curso ni para el saldo del
  alumno. Cambiarlo altera lo que se cobra en esas funciones; queda reportado, no corregido acá.
- **Lectura atrasada:** como en la US #7901, con `llm.consumption.async-persist` el chequeo puede ver un consumo
  unos instantes viejo y dejar pasar una corrección más.
- **Cuota propia del corrector** (H02 T5): el juez sigue usando el presupuesto de la función `evaluator`.

## 3. Evidencia de prueba

- `AiCorrectionRefinerTest`: bolsa agotada no llama a ningún modelo; con saldo la bolsa se consulta antes de
  invocar; un curso sin IA o sin dato de modo, el camino con IA apagado y una respuesta ya resuelta o
  sospechosa no leen la bolsa; con su interruptor encendido corta, y apagado ni la lee.
- `OpenAnswerCorrectionServiceTest`: sin decisión de IA, toda salida es `NO_AI` con `needs_review: true`, aun
  con cobertura completa; el resultado rechaza un `NO_AI` sin revisión.
- `EmbeddingOpenAnswerSimilarityTest` y `EmbeddingUsageRecordingTest`: la consulta y el lote viajan y se
  persisten con el corrector y el curso.
- `OpenAnswerCorrectionBudgetIT` (L7.3), contra Postgres real y embeddings por el proveedor fake con precio: con
  saldo la llamada queda en `ai_call_log` con `open_answer_grader`, el curso y el `request_id`, y el consumo del
  curso sube exactamente en el costo registrado (CA2); en un curso sin IA no hay registro ni consumo (CA4).
- `OpenAnswerCorrectionFallbackIT` (L7.4): bolsa agotada sale `NO_AI`, `needs_review: true`, sin llamadas ni
  consumo (CA1, CA3), con el corte del evaluador apagado; sin dato de modo, igual (CA5); con el interruptor
  del corrector apagado, la bolsa gastada no lo frena.
- `OpenAnswerCorrectionIT`: con el camino con IA apagado, una paráfrasis queda para el docente sin llamadas ni
  consumo (CA6).
