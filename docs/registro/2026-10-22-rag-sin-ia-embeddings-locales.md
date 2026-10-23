# RAG sin IA con embeddings en proceso (2026-10-22)

> **Nota (2026-10-23):** el punto 4 de este registro quedó superado por
> [`2026-10-23-curso-sin-ia-gates.md`](2026-10-23-curso-sin-ia-gates.md) solo en cuanto a
> `UNKNOWN`: con embeddings `onnx-local`, el RAG ya no se bloquea si Courses no responde.
> Con embeddings externos, `UNKNOWN` sigue fail-closed.

**Fecha:** 2026-10-22 · **Problema:** `prob-rag-sin-ia-embeddings-locales` · **Feature:** `fix/rag-always-on`
· **Contratos:** aditivo (OpenAPI 4.4.0 → 4.10.0) · **Migración:** ninguna nueva; renumera V173→V176 y V174→V177

---

## 1. Decisión anterior y motivo del cambio

El registro [G03 — Curso sin IA = cero LLM (2026-10-20)](2026-10-20-g03-curso-sin-ia-sin-llm.md)
fijó que una cohorte sin IA **no consume ningún modelo, de pago, local ni de embeddings** en ningún
dominio, y que el RAG de esas cohortes responde 409 `AI_DISABLED` y deja la ingesta en
`DEFERRED_NO_AI`. Esa sigue siendo la regla para todo lo que invoca un modelo generativo.

El 2026-10-13 el equipo adoptó `provider-onnx-local` como embeddings por defecto
([registro](2026-10-13-onnx-default-embeddings.md)): vectoriza **en proceso**, el material no sale del
servicio y no tiene costo por llamada. Con ese proveedor, bloquear el RAG de una cohorte sin IA no
protege ningún gasto y sí deja el material sin indexar:

- Si el curso empieza sin IA y luego la habilitan, el material quedó diferido y no está listo.
- La subida directa de material responde 409 y no hay forma de dejarlo preparado.
- El curso sin IA no puede consultar su propio material.

**Motivo del cambio:** permitir el RAG (ingesta, indexado, reindexado, consulta y benchmark) en una
cohorte **confirmada** sin IA cuando su función `embedding` es `onnx-local`, manteniendo intacta la
regla “cero modelos” para todo lo demás y para cualquier embedding de un proveedor externo.

---

## 2. Regla vigente

1. **Cohorte con IA (`AI_ENABLED`):** sin cambios.
2. **Cohorte confirmada sin IA (`NO_AI`) + función `embedding` habilitada con proveedor `onnx-local`:**
   - La ingesta, el worker, el reindexado y la reanudación de diferidos indexan el material (sin OCR
     ni modelos generativos).
   - `POST /rag/chat` vectoriza la pregunta en proceso y responde con síntesis extractiva
     (`answerExtractively`), sin invocar ningún modelo, sin cuota del curso y sin gate económico.
   - `POST /admin/rag/benchmark/runs` mide recuperación con el modelo del curso.
   - Si el embedding falla (timeout, vector inválido, configuración, proveedor o presupuesto del
     gateway), la consulta degrada a búsqueda léxica; nunca devuelve 500 por una operación gratuita.
   - Una modalidad forzada a `sin-ia` por configuración se respeta: no se vectoriza.
3. **Cohorte `NO_AI` con embeddings de un proveedor externo:** se conserva `409 AI_DISABLED` y
   `DEFERRED_NO_AI`. Nunca se gasta en un curso sin IA.
4. **`UNKNOWN` (Courses no responde, 404 o cohorte inexistente):** sigue fallando cerrado, igual que
   la decisión D1 del registro 2026-10-20. La excepción **no** alcanza a una cohorte no confirmada.
5. **AI Gateway (`llm.course-ai.enforce`):** la guarda de curso deja pasar únicamente las llamadas con
   dominio `RAG` y proveedor `onnx-local`; cualquier otra llamada de un curso sin IA sigue cortada
   con `AI_DISABLED`.
6. **Sin cambios:** tutor, generador, calibración, evaluador, agente, desafío personalizado y
   moderación conservan el comportamiento del registro 2026-10-20.

---

## 3. Implementación por componente

- **`CourseAiGuard`:** `ragAccess` resuelve el acceso (`AI_ENABLED`, `IN_PROCESS`, `BLOCKED`) con una
  sola lectura del modo; `allowsRag/requireRag` aplican la excepción solo con `NO_AI` confirmado y una
  falla del puerto se trata como `UNKNOWN`.
- **`InProcessEmbeddings`:** resuelve la función `embedding` del curso o la global (ADR-027) y dice si
  el deployment es `onnx-local`. Fail-closed y con log si no se puede verificar.
- **`RagChatService`:** el chat sin IA usa el mismo scope `RAG + cohorte` para vectorizar y responde
  de forma extractiva; ante una falla esperable cae a léxico con `metrics.recordFallback("embedding")`.
  El camino `IN_PROCESS` no pasa por la admisión económica (`validate`/`invoke`) porque no cuesta, y
  suma la métrica propia `llm.rag.retrieval.local` además de la modalidad `SIN_IA`.
- **`RagIngestionService`, `RagIngestionJobWorker`, `RagReindexService`,
  `RagDeferredIngestionResumeWorker`:** usan `allowsRag/requireRag` en lugar de la guarda general.
- **`RagBenchmarkService`:** mide con el modelo del curso
  (`EmbeddingInvocationService.embedWithCourseModel`) pero registra la llamada como `PLATFORM`/sin
  cohorte, para no descontar de la bolsa del curso medido ni usar el modelo global por error.
- **`GatewayCourseAccess`: `requireForCall(attribution, provider)`:** aplica la excepción de
  `RAG + onnx-local` validando la cohorte (`UNKNOWN` fail-closed). La clave del proveedor se comparte
  desde `provider-spi` (`ProviderKeys`).
- **`GatewayExecutor`:** los proveedores en proceso no consumen el tope diario de `EMBEDDING` (no
  tienen costo); su uso se sigue registrando en el `GatewayUsageLog`. Los externos cuentan igual.
- **`RagIngestionJobRepository.expireDeferred`:** transaccional; si falla la traza del dead letter no
  queda un trabajo cerrado sin registro.

---

## 4. Consecuencias y límites acordados

- **`MATERIAL_INDEXED`:** un trabajo que se difundió publicó `MATERIAL_INDEXED {chunk_count: 0}` y el
  índice único `event_outbox_unique_material_result` (V98) rechaza un segundo resultado para el mismo
  `(material, versión)`. Por eso, cuando el material se indexa estando el curso sin IA, **no se emite
  un segundo evento** con el conteo real. Informarlo requiere una **versión nueva del material**
  (flujo de Tema 02); queda como acuerdo bilateral, sin cambio de contrato en este PR.
- **Ventana de reanudación:** la reanudación de diferidos usa la copia de staging
  (`llm.rag.staging.max-age-hours`, 24 h, medida desde `created_at`). Después de esa ventana la URL
  prefirmada venció y hace falta una versión nueva del material. Los trabajos vencidos pasan a
  `DEAD_LETTER` (`STAGING_EXPIRED`) **también en cohortes con embeddings externos**, que antes
  esperaban a que se habilitara la IA: no se les emite un evento nuevo, así que el docente debe volver
  a publicar el material. Es una consecuencia conocida y se comunica en el aviso a Temas 02 y 12.
- **Gate económico:** una respuesta `IN_PROCESS` no pasa por la admisión económica del chat; antes
  podía recibir 403 o `StudentBudgetRejected` por una operación sin costo.
- **Costo:** una llamada `onnx-local` ya **no** consume el tope diario de `EMBEDDING` (no tiene
  costo); queda registrada en el `GatewayUsageLog` para observabilidad. Los proveedores externos
  siguen contando como antes.

---

## 5. Contratos

- **OpenAPI (`llm-service.openapi.yaml` 4.4.0 → 4.10.0, aditivo):** la nota se renumera al
  integrar con `develop`, que ya había usado 4.5.0, 4.6.0 y 4.7.0. Documenta el 200 de `/rag/chat`,
  `/rag/documents`, la ingesta y `/admin/rag/benchmark/runs` en cohortes confirmadas sin IA con
  `onnx-local`, y que el 409 se conserva para embeddings externos y `UNKNOWN`. Sin cambios de esquema.
- **AsyncAPI:** sin cambios. El evento `MATERIAL_INDEXED` conserva su forma y la regla de no emitir un
  segundo resultado por material y versión.
- **Migraciones:** ninguna nueva. Se renumeran `V173__practical_inference_operations` → `V176` y `V174__practical_grader_budget` → `V177`: el PR #265 ya había llevado bases a V175 y Flyway (sin out-of-order) no aplica una versión menor a la última aplicada. Son aditivas (tablas nuevas y un CHECK ampliado), independientes de V175, y `GatewayEconomicUpgradeIT` espera el nuevo orden (V175, V176, V177).

---

## 6. Evidencia de prueba

- `CourseAiGuardRagTest`, `InProcessEmbeddingsTest`.
- `RagChatServiceAiDisabledTest`: sin IA + ONNX responde extractivo sin modelo; fallback léxico ante
  timeout, presupuesto agotado y configuración inválida; modalidad forzada a léxico; `UNKNOWN` sigue
  en 409.
- `EmbeddingInvocationServiceTest`: el benchmark usa el deployment del curso y conserva la atribución
  de plataforma.
- `RagBenchmarkServiceAiDisabledTest`: curso sin IA mide con `onnx-local` y nunca con el global pago.
- `RagIngestionServiceAiDisabledTest`, `RagIngestionJobWorkerNoAiTest`, `RagReindexServiceNoAiTest`,
  `RagDeferredIngestionResumeWorkerTest`, `GatewayExecutorCourseGuardTest`.
- Gate local: `./mvnw verify` (tests + Checkstyle + PMD + cobertura) y `./mvnw javadoc:javadoc -pl app`.

---

## 7. Pendientes y acuerdos

1. **Temas 02 y 12:** aviso escrito en
   [`docs/contracts/equipos/aviso-rag-sin-ia-embeddings-locales.md`](../contracts/equipos/aviso-rag-sin-ia-embeddings-locales.md):
   con embeddings en proceso, `/rag/chat`, `/rag/documents` y `/admin/rag/benchmark/runs` responden
   200 en cohortes confirmadas sin IA. Falta el OK de ambos equipos en el PR antes del merge.
2. **Tema 02:** definir si necesita conocer el `chunk_count` real del material indexado sin IA
   (implicaría una versión nueva de material).
3. **Seguimiento local:** evaluar una caché corta para `InProcessEmbeddings.forCourse` si la métrica
   muestra presión; hoy son dos consultas indexadas por llamada.
