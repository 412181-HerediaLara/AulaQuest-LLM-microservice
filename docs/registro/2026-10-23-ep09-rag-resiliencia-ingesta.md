# RAG: ingesta sin pérdida ante fallas recuperables (2026-10-23)

**Fecha:** 2026-10-23 · **Rama:** `fix/ep09-rag-casos-borde` · **Contratos:** sin cambios
(OpenAPI/AsyncAPI idénticos) · **Migración:** ninguna

---

## 1. Decisión anterior y motivo del cambio

La ingesta RAG clasificaba las fallas del proveedor en proceso (`onnx-local`) como
`ProviderFailure.UNKNOWN`, que `RagErrorClassifier` trata como permanente. Una caída transitoria del
motor ONNX —CPU saturada, `OrtException`, modelo que no puede inferir en ese instante— mandaba el
material a `DEAD_LETTER` **en el primer intento**, sin reintento, sin diferimiento y sin reindexado.
El chat, además, solo degradaba a léxico ante timeout o vector inválido: una `ProviderException` del
proveedor de embeddings (incluido onnx) se propagaba como error de servidor en vez de responder.

**Motivo del cambio:** *ningún material publicado por Tema 02 queda sin indexar por una falla
recuperable del servicio*. onnx es gratuito y no tiene cuota; cuando falla, es saturación, no un
material inválido.

---

## 2. Regla vigente

1. **Falla del motor en proceso = saturación recuperable.** `OnnxLocalProviderAdapter` emite
   `ProviderException` con `ProviderFailureCategory.PROVIDER_FAILURE`; la ingesta reintenta con
   backoff (4 intentos) y solo entonces descarta con `RETRIES_EXHAUSTED`.
2. **El chat nunca responde 503 por embeddings.** Una caída del proveedor de embeddings degrada a
   recuperación léxica si el fallback está habilitado; si está apagado, responde `UNAVAILABLE` (200).
   Aplica al camino CON IA y al camino en proceso (`IN_PROCESS`).
3. **La exención de presupuesto del proveedor en proceso no depende del case.** La clave se compara
   normalizada (`trim` + minúsculas), igual que `ProviderRegistry`. Con el tope de `EMBEDDING`
   agotado, una llamada `onnx-local` (en cualquier grafía) se completa y no incrementa contadores.
4. **Un vector con `NaN`/`Inf` es inválido.** Se rechaza como `InvalidEmbeddingException`: el job
   queda `FAILED` reintentable y el chunk vuelve a la cola de reindexado. No va a DLQ.
5. **Un cambio de modo IA de la cohorte a mitad del job no descarta material.** `CourseAiDisabledException`
   se trata como diferimiento (`DEFERRED_NO_AI` + `MATERIAL_INDEXED{chunk_count:0}`), con el mismo
   camino de reanudación y la misma expiración a 24 h que un material recibido sin IA.
6. **Sin cambios:** reindexado, staging, extracción, idempotencia, contrato de eventos y códigos de
   fallo existentes.

---

## 3. Implementación por componente

- **`OnnxLocalProviderAdapter`:** el `RuntimeException` del motor se envuelve con
  `ProviderFailure.of(PROVIDER_FAILURE)` en lugar de la categoría `UNKNOWN` heredada.
- **`RagChatService`:** `respondWithAi` y `respondWithoutModel` capturan `ProviderException` además
  de las fallas ya cubiertas; el resto de las excepciones permanentes (`InvalidEmbedding`,
  `EmbeddingConfiguration`) conserva su tratamiento.
- **`LocalProviderCall`:** `with(...)` normaliza la clave antes de compararla con
  `ProviderKeys.ONNX_LOCAL`; `GatewayBudget.check/record` quedan exentos como antes.
- **`EmbeddingInvocationService`:** `validate` y `validateBatch` rechazan componentes no finitos
  después de validar la dimensión. Un vector nulo dentro de un lote sigue tolerándose.
- **`RagIngestionJobWorker` / `RagJobFailureClassifier`:** `isCourseAiDisabled` reconoce la excepción
  en la cadena de causas y el worker la difiere con `failures.deferAndReport(job)`, conservando la
  copia del staging.

---

## 4. Fuera de alcance (decisiones registradas)

- **Presupuesto de un proveedor externo agotado:** se mantiene el DLQ actual. Reencolar hasta el
  próximo período requiere un estado/campo nuevo en la cola (migración Flyway), que esta tarea no
  autoriza.
- **Arranque con onnx mal configurado:** se conserva el fail-fast.
- **Persistencia del presupuesto:** sigue en memoria.

---

## 5. Evidencia de prueba

Casos nuevos o ampliados (JUnit 5, sin dependencias nuevas):

| Clase | Cubre |
|---|---|
| `OnnxLocalProviderAdapterTest` | La falla del motor sale con categoría `PROVIDER_FAILURE` (S22) |
| `RagErrorClassifierTest` | Esa categoría se clasifica como transitoria (S22) |
| `GatewayBudgetLocalProviderTest`, `GatewayExecutorLocalBudgetTest`, `GatewayLocalBudgetRandomTest` | Exención de presupuesto con tope agotado y cualquier grafía de la clave (S25, R02) |
| `LocalProviderCallTest` | La marca alcanza `onnx-local`, `ONNX-LOCAL`, `Onnx-Local` y `" onnx-local "` |
| `RagChatFallbackTest`, `RagChatServiceBranchesTest`, `RagChatSinIaTest` | Degradación a léxico y `UNAVAILABLE` sin fallback, en CON IA e `IN_PROCESS` (S43–S45) |
| `EmbeddingInvocationServiceTest` | Rechazo de `NaN`/`Inf` y lotes de 0, 1, 16, 17 y 1000 textos de 0–5000 caracteres (S29, R03) |
| `RagIngestionJobWorkerTest` | `CourseAiDisabledException` se difiere, no se descarta (S05/S06) |
| `RagIngestionResilienceTest` | Secuencias aleatorias de fallas (R01), modo IA oscilante (R04) y convergencia del reindexado (R05) |

---

## 6. Documentos relacionados

- [RAG sin IA con embeddings en proceso (2026-10-22)](2026-10-22-rag-sin-ia-embeddings-locales.md)
- [ONNX local como embeddings por defecto (2026-10-13)](2026-10-13-onnx-default-embeddings.md)
- [G03 — Curso sin IA = cero LLM (2026-10-20)](2026-10-20-g03-curso-sin-ia-sin-llm.md)
