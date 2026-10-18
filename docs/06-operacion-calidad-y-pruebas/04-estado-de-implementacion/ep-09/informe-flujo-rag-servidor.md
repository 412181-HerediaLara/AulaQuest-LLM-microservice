# Informe — Flujo RAG (EP-09) en el servidor 2 `mk-luisao-01`

> **Fecha:** 2026-10-16 · **Rama:** `feature/ep09-documentacion-flujo-rag` · **Épica:** EP-09 (RAG)
> **Servicio:** `llm-service` (Tema 07) · **Imagen auditada:** `iwachito/llm-service:v12`
> **Host:** `mk-luisao-01` (`sorias@186.182.86.167:8080`, Ubuntu 24.04.4 LTS, 15 GiB RAM)
> **Método:** auditoría **de solo lectura**. Solo se ejecutaron `SELECT` (psql), `docker ps|stats|logs|inspect`
> y consultas GET a `/actuator`. No se publicaron eventos, no se crearon intentos ni documentos y no se
> ejecutó ningún script que escriba en Kafka o en la base. Las tareas de la sección final son propuestas,
> **no** se crearon en Taiga.

---

## 1. Resumen ejecutivo

| Flujo | Estado | Observación |
|---|---|---|
| Ingesta e indexado (multipart + Kafka) | 🟡 | Funciona por multipart; el camino por evento `courses.events` **falla silenciosamente** (traceparent ausente, 8 eventos a dead-letter). |
| Embeddings reales (ONNX `multilingual-e5-base`) | 🟢 | 249/249 chunks vectorizados con el modelo correcto, 0 sin vector, costo US$ 0. |
| Retrieval + chat con citas | 🟢 | Tutor contestó 14/16, 1 bloqueado por `off_topic`, 2 no disponibles. Sin cruces de cohorte. |
| Emisión de eventos (`llm.events`) | 🟢 | `MATERIAL_INDEXED` (2) y `SCORE_CALCULATED` (32) publicados; outbox sin pendientes. |
| Dead-letter | 🔴 | 8 rechazos de `courses.events` por header `traceparent`; 4 de `llm.events` por payload inválido. |
| Rendimiento del host/servicio | 🟢 | RAM 1,7 GiB de 4 GiB, CPU en reposo, Hikari sin timeouts, GC saludable. |
| Consumo / tokens | 🟢 | ONNX 78.756 tokens de entrada (US$ 0); tutor real US$ 0,0188; moderador US$ 0,0094. |

**Conclusión:** la cadena de valor del RAG (vectorización + búsqueda + respuesta con citas) está operativa y
medida. El punto más crítico es la **integración por evento con Cursos**: los eventos que deberían disparar la
ingesta se están descartando por falta de `traceparent`, y hoy no hay alarma que avise de esa pérdida.

---

## 2. Entorno y configuración efectiva

### 2.1 Contenedores

| Contenedor | Imagen | Estado al auditar |
|---|---|---|
| `llm-service` | `iwachito/llm-service:v12` | healthy |
| `tpi-llm-postgres` | `pgvector/pgvector:pg16` | healthy (base `llm`, usuario `llm`) |
| `mesh-llm` | `tailscale/tailscale:v1.102.3` | sidecar de red (el servicio comparte su namespace) |

- Proyecto compose: `/home/sorias/llm-service/compose.server.yaml` (sin puertos publicados; acceso interno).
- **Recreación durante la auditoría:** la instancia original (`b452b85b89df`) corrió ~13,2 h desde ~03:43 UTC;
  a las **17:28:52 UTC** el contenedor fue recreado como `7e902ef5b13d` (sin `RestartCount`, contenedores
  recientes). **Las métricas de Micrometer de la sección 6 son un snapshot ~16:54 UTC de la instancia
  anterior**; al reiniciar, los contadores en memoria se resetean (ver §7).

### 2.2 Configuración efectiva (variables relevantes, sin secretos)

```
SERVER_PORT=8084            MANAGEMENT_PORT=8085         SPRING_PROFILES_ACTIVE=dev
LLM_KAFKA_ENABLED=true      KAFKA_BOOTSTRAP=tpi-plataforma.tail767776.ts.net:9092
LLM_ONNX_LOCAL_ENABLED=true LLM_ONNX_LOCAL_MODEL_ID=multilingual-e5-base  LLM_ONNX_LOCAL_THREADS=2
LLM_RAG_OCR_ENABLED=true    LLM_RAG_EMBEDDINGTIMEOUTMS=90000  LLM_RAG_REINDEX_BATCH_SIZE=16
LLM_RAG_PRESIGNED_ALLOWED_HOSTS=tpi-plataforma.tail767776.ts.net:3900
LLM_RAG_STAGING_DIR=/var/lib/llm/rag-staging  LLM_RAG_STAGING_MAX_TOTAL_MB=500
LLM_TUTOR_RETRIEVAL_ENABLED=true  LLM_TUTOR_RETRIEVAL_TIMEOUT_MS=3000
LLM_TUTOR_TRUSTEDSERVICE=practical-challenge-service  LLM_GENERATOR_REQUIRE_MEMBERSHIP=false
JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=50 -XX:G1PeriodicGCInterval=60000
```

- Modelo ONNX montado en `/models/multilingual-e5-base`: `model_quantized.onnx` (278,6 MB) + `tokenizer.json` (~17 MB).
- Perfil `dev` activo ⇒ el proveedor `fake` sigue cargado junto al real (ver §5 y §7).

---

## 3. Flujo RAG end-to-end (mapa)

```
Entradas                 Staging            Extracción            Chunking        Embeddings        Índice            Consulta
───────────────────────  ────────────────   ──────────────────    ────────────    ──────────────    ──────────────    ──────────────
POST /api/llm/rag/        RagMaterial        TikaDocumentExtr.     TextChunker     EmbeddingInv.     PgVectorStore     RagRetrieval
  documents (multipart)   Prefetcher         Tess4j (OCR)          RagVisualIndex  → provider        (pgvector/HNSW)   Service
Kafka courses.events →    LocalMaterial      HtmlExtraction        (tablas,        onnx-local        + PgLexical       RagChatService
  CourseMaterialListener  StagingAdapter     VideoTranscript       diagramas)                        (Postgres FTS)    → tutor
  → RagIngestionJob       (SHA-256)          PdfBoxTable/PdfDiagram
                          ↓ RagIngestionJobWorker (@Scheduled, cola Postgres SKIP LOCKED)
```

Clases y ubicación (módulo `app`, hexagonal):

| Etapa | Componente | Archivo |
|---|---|---|
| Entrada REST | `RagController` (`/api/llm/rag/**`) | `adapter/in/web/RagController.java` |
| Entrada Kafka | `CourseMaterialListener` (`courses.events`) | `messaging/kafka/consumer/CourseMaterialListener.java` |
| Encolar / prefetch | `RagMaterialIngestionService`, `RagMaterialPrefetcher` | `application/service/…` |
| Worker de ingesta | `RagIngestionJobWorker` (`@Scheduled`, `claimNextQueued` con `SKIP LOCKED`) | `application/worker/RagIngestionJobWorker.java` |
| Descarga por referencia | `PresignedObjectDownloadAdapter` (allowlist, SHA-256, topes) | `infrastructure/rag/PresignedObjectDownloadAdapter.java` |
| Extracción | `TikaDocumentExtractionAdapter`, `Tess4jOcrAdapter`, `HtmlExtractionAdapter`, `VideoTranscriptExtractionAdapter`, `PdfBoxTableExtractionAdapter`, `PdfDiagramDetectionAdapter` | `infrastructure/rag/…` |
| Chunking / visual | `TextChunker`, `RagVisualIndexer` | `domain/rag/TextChunker.java`, `application/service/RagVisualIndexer.java` |
| Embeddings | `EmbeddingInvocationService` (lotes de 16) → `DeploymentEmbeddingAdapter` | `application/service/EmbeddingInvocationService.java` |
| Proveedor ONNX | `OnnxLocalProviderAdapter`, `OnnxTextEmbedder` | `provider-onnx-local/…` |
| Índice | `PgVectorStoreAdapter` (`embedding <=> ?`, HNSW), `PgLexicalIndexAdapter` (FTS) | `adapter/out/persistence/…` |
| Retrieval | `RagRetrievalService`, `RagQueryService`, `TutorMaterialLookup` | `application/service/…` |
| Chat con citas | `RagChatService` (política de soporte, abstención, fallback a léxico) | `application/service/RagChatService.java` |

Detalle del proveedor ONNX (`OnnxLocalProviderAdapter`): prefijos de e5 (`query:` / `passage:`),
pooling `MEAN`, sesión acotada a **2 hilos intra-op / 1 inter-op** y un ejecutor de **un solo hilo** (los
textos de un lote se procesan de a uno). El `tokens` reportado es el `inputTokenCount` real del tokenizador.
Precio configurado `llm.gateway.pricing.usd-per-1k-tokens.onnx-local = 0.0`.

---

## 4. Flujo de eventos (validación de envío/recepción)

### 4.1 Qué consume y produce

| Dirección | Topic | Evento | Componente |
|---|---|---|---|
| Consume | `courses.events` | `COURSE_MATERIAL_PUBLISHED` | `CourseMaterialListener` (valida sobre, headers e idempotencia) |
| Consume | `courses.events` | `COURSE_MATERIAL_RETIRED` | idem → `RagMaterialRetirementService` |
| Consume | `courses.events` | `COURSE_ARCHIVED` | idem → `retireCourse` |
| Consume | `llm.events` | `ATTEMPT_CLOSED` | `PracticeAttemptClosedListener` |
| Consume | `chat.events` | `MODERATION_DECISION_REVERSED` | `ModerationReversalListener` |
| Produce | `llm.events` | `MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED` | `RagIngestionFailureReporter` (clave = `material_id`) |
| Produce | `llm.events` | `SCORE_*`, `EVALUATOR_UNAVAILABLE/RECOVERED` | `EvaluationOutcomeRecorder` |
| Produce | `llm.events` | `MODERATION_DECISION_RESOLVED/EXPIRED` | `ModerationEventPublisher` |

- Productor vía **outbox transaccional** (`EventOutboxRepository`) y relay programado (`EventOutboxRelay`),
  con headers `eventId`, `eventType`, `traceparent`, `X-Request-Id`.
- Idempotencia de consumo: reserva previa en `llm.kafka_consumed_events` (40 filas registradas).

### 4.2 Evidencia de envío/recepción

| Evidencia | Valor |
|---|---|
| `event_outbox` (todos publicados) | `SCORE_CALCULATED` 32/32 · `MATERIAL_INDEXED` 2/2 · `MODERATION_DECISION_EXPIRED` 2/2 |
| Log de relay | `Evento publicado [eventType=MATERIAL_INDEXED, topic=llm.events]` (2026-10-16 04:01:15) |
| `kafka_consumed_events` | 40 eventos consumidos |
| `event_dead_letter` | 8 de `courses.events` + 4 de `llm.events` (detalle en §7.1) |

**Veredicto:** la **emisión** está sana (0 pendientes en outbox). La **recepción** desde Cursos es el eslabón
débil: eventos reales quedaron en dead-letter y no produjeron material.

---

## 5. Estado operativo del RAG (base persistente, válida tras el reinicio)

| Métrica | Valor |
|---|---|
| Tamaño de la base | 19 MB (tabla mayor: `rag_chunks` 2,6 MB) |
| Documentos | 2 activos, 0 retirados |
| Chunks | 249, todos `embedding_model = onnx-local:multilingual-e5-base`, **0 sin vector** |
| Distribución por tipo | `TABLE` 128 · texto `''` 113 · `DIAGRAM` 8 |
| Largos | texto/tabla avg ~808–846, max 1001; diagrama max 1523 |
| Jobs de ingesta | 2, ambos `SUCCEEDED`, `attempts=0` |
| Política de soporte | `min_score=0.818`, `top_k=8`, `min_chunks=2`, `exclude_suspect_chunks=false` |
| Despliegue `embedding` | `multilingual-e5-base` (onnx-local, ENABLED, estado `CANDIDATE`) |

Documentos:

| `id` | Cohorte | Archivo | Chunks | Activo | Subido |
|---|---|---|---:|---|---|
| `715bb259…` | `0776184b…` | Resumen_U4_Observabilidad.pdf | 35 | sí | 2026-10-15 05:25 |
| `4e1fbecb…` | `0b72e02a…` | TUP_PIV_FE_TEO_U2_ANGULAR_MODERNO.pdf | 214 | sí | 2026-10-16 04:01 |

Índice: `rag_chunks_hnsw_idx` (HNSW `vector_cosine_ops`, `m=16`, `ef_construction=64`) +
btree por `document_id` y `embedding_model`.

Benchmark de calidad (`rag_benchmark_runs`, cohorte `0b72e02a…`):

| Corrida | Fecha | Recall@3 | Cita | Abstención | Cruces | KPI |
|---|---|---:|---:|---:|---:|---|
| `fbc0ce17…` | 16/10 04:16:33 | **1,00** | 0,93 | 0,07 | 0 | ✅ |
| `ebc5506c…` | 16/10 04:17:22 | 0,71 | 0,50 | 0,50 | 0 | ❌ |
| `ea07d165…` | 16/10 04:17:22 | 0,71 | 0,50 | 0,50 | 0 | ❌ |

> Las dos últimas comparten timestamp exacto y métricas idénticas ⇒ probable corrida duplicada (ver §7.3).

---

## 6. Rendimiento y consumo

### 6.1 Host y servicio (snapshot ~16:54 UTC, instancia `b452b85b89df`, uptime 47.451 s)

| Indicador | Valor |
|---|---|
| RAM servicio | 1,695 GiB / 4 GiB (42 %) |
| CPU servicio | ~0,58 % en reposo · `system_cpu_usage` 0,29 |
| Heap | Old Gen 158 MB / 2 GiB · Eden 39 MB · Metaspace 162 MB |
| Hilos | 79 · PIDs 95 |
| HikariCP | pool 10, activas 0, idle 10, **timeouts 0** (227.410 adquisiciones) |
| GC (G1) | 788 *Periodic Collection* + 29 *Humongous* + 4 *Evacuation* (≈1/min por `G1PeriodicGCInterval=60000`) |

### 6.2 Latencias (instancia anterior)

| Operación | Muestras | Suma | Media |
|---|---:|---:|---:|
| Ingesta de material (214 chunks) | 1 | 82,925 s | **82,9 s** |
| Embeddings (gateway) | 421 | 77,888 s | **185 ms** |
| Tutor (gateway) | 16 | 14,754 s | ~922 ms |
| Moderador (gateway) | 17 | 8,477 s | ~499 ms |

### 6.3 Tokens y costo (fuente: `llm.ai_call_log`, 609 filas)

| Función | Proveedor / modelo | Llamadas | Tokens in | Tokens out | Costo US$ | Lat. media |
|---|---|---:|---:|---:|---:|---:|
| EMBEDDING | onnx-local / multilingual-e5-base | 421 | **78.756** | 0 | 0,0000 | 185 ms |
| GENERATOR | fake / fake-generator | 72 | 19.910 | 3.997 | 0,0000 | 4 ms |
| MODERATOR | openai-compatible / gpt-oss-20b | 49 | 16.379 | 280 | 0,0094 | 576 ms |
| TUTOR | openai-compatible / gpt-oss-120b | 34 | 30.650 | 3.614 | 0,0188 | 903 ms |
| EVALUATOR | fake / fake-evaluator-v1 | 18 | 17.386 | 1.410 | 0,0000 | 8 ms |
| TUTOR | fake / fake-socratic-v1 | 6 | 4.224 | 214 | 0,0000 | 10 ms |
| EMBEDDING | fake / fake-embedding-768 | 3 | 6.736 | 0 | 0,0000 | 2 ms |

**Resultados (`outcome`):** EMBEDDING OK 424; EVALUATOR OK 21 / PROVIDER_ERROR 3; GENERATOR OK 72;
MODERATOR OK 46 / TIMEOUT 2 / INVALID_RESPONSE 1; TUTOR OK 37 / TIMEOUT 2 / PROVIDER_ERROR 1.

### 6.4 Métricas RAG del gateway (snapshot)

- `llm_gateway_tokens_total{function=embedding}` = 78.756 (in), 0 (out).
- `llm_rag_ingestion_chunks_total{source_type=file}` = 214; `…pages_total{route=text}` = 29.
- `llm_rag_ingestion_duration_seconds_sum{status=success}` = 82,925 s.
- `llm_tutor_interactions_total` = answered 14 · blocked 1 · unavailable 2.
- `llm_tutor_retrievals_total` = used 10 · empty 6.
- `llm_tutor_intents_total` = legitimate 16 · off_topic 1.
- Consumo de tutor real: `llm_gateway_cost_usd_total{function=tutor,model=gpt-oss-120b}` = US$ 0,0107094;
  moderador = US$ 0,003519 (el `ai_call_log` acumula un histórico mayor).

> **Nota:** `llm_rag_query_*`, `llm_rag_retrieval_*`, `llm_rag_modality_*` y `llm_rag_abstentions*` **no
> aparecieron** en el snapshot: o no hubo consultas por `/api/llm/rag/chat` (solo tutor vía Capa 3) o los
> contadores se resetearon con el reinicio.

---

## 7. Bugs y bugs potenciales

### 7.1 🔴 Ingesta por evento descartada por `traceparent` ausente (alto)

8 eventos `courses.events` terminaron en `llm.event_dead_letter` con motivo
*«header traceparent ausente o no es un W3C Trace Context válido»* (2026-10-12 23:38 → 2026-10-14 08:00).
`CourseMaterialListener` valida headers con `EnvelopeValidation` **antes** de encolar; sin `traceparent`
el material **no se indexa**. La descarga por referencia (URLs prefirmadas) se redacta al registrar el
rechazo, pero **no hay alerta** que avise de la pérdida.

- Evidencia: `SELECT source_topic, reason, count(*) FROM llm.event_dead_letter GROUP BY 1,2`
  → `courses.events | header traceparent… | 8`.
- Impacto: material publicado por Cursos invisible para el tutor; el RAG queda «vacío» sin señal.
- Consecuencia secundaria: los 2 documentos actuales entraron por **multipart** (`POST /documents`), no por
  evento; el camino Kafka exitoso no está demostrado en producción reciente.

### 7.2 🟠 Métrica de jobs incoherente con la base (medio)

`llm_rag_ingestion_jobs_total{state="queued"}=1` y `{state="succeeded"}=1`, pero `rag_ingestion_jobs`
tiene **2 jobs `SUCCEEDED`**. La métrica se incrementa en `RagMetrics.recordJobStateTransition` (contador por
transición), no refleja el estado real de la cola. Es engañosa para alertar sobre trabajos atascados.

### 7.3 🟠 Benchmark del RAG sin idempotencia (medio)

Dos corridas (`ebc5506c…`, `ea07d165…`) con timestamp idéntico y métricas idénticas ⇒ el
`POST /api/llm/admin/rag/benchmark/runs` no deduplica corridas concurrentes.

### 7.4 🟠 Generador demo activo en el servidor con material falso multi-cohorte (alto)

Logs de arranque: `llm.generator.jobs.producer=demo` y `llm.generator.demo-material.all-cohorts=true`
("*toda cohorte ve el material de la cohorte f8af2e04…*") con modelo `fake-generator`. En un entorno de
servidor esto expone preguntas simuladas a **todas** las cohortes y contamina el `ai_call_log`.

### 7.5 🟠 `GatewayCourseAiEnabledClient` responde 401 (medio)

Log: `No se pudo consultar ai_enabled a Courses: HTTP 401`. La consulta de habilitación de IA por curso
falla por token/scope; el servicio degrada pero la verificación de política de IA por curso queda inactiva.

### 7.6 🟠 Sobrefragmentación de tablas (medio)

El PDF Angular generó **128 chunks `TABLE`** (~846 caracteres c/u) de 214 totales: cada tabla y sus
encabezados repetidos producen múltiples fragmentos, inflando el costo de embeddings y el ruido del índice.

### 7.7 🟠 `401` repetidos en endpoints de administración de consumo (medio)

`http_server_requests` muestra decenas de `401` en `/api/llm/admin/consumption/{summary,domains,providers,
timeseries,users}` (11–31 cada uno). Un tablero de consumo está consultando sin credenciales válidas.

### 7.8 🟡 Métricas de material huérfanas (bajo)

`llm_rag_ingestion_material_*{materialId="4245ef55…"}` sigue expuesta aunque ese material ya no existe en
`rag_documents`; el gauge de detalle no expira al borrarse/reemplazarse el material.

### 7.9 🟡 `latency_seconds_max = 0` en métricas del gateway (bajo)

`llm_gateway_latency_seconds_max` y `llm_gateway_routing_duration_seconds_max` son 0 para todas las
funciones pese a `sum`/`count` no nulos: falta configurar la publicación de máximos (Micrometer/distribution).

### 7.10 🟡 `page_type` vacío en lugar de `NULL`/`TEXT` (bajo)

113 chunks de texto tienen `page_type = ''` (cadena vacía) en vez de `NULL` o un valor `TEXT` explícito;
dificulta los `GROUP BY` y las consultas de calidad.

### 7.11 🟡 Inconsistencia de contrato AsyncAPI (bajo)

El AsyncAPI principal declara `COURSE_MATERIAL_INGESTION_FAILED` mientras el código y el contrato bilateral
emiten `MATERIAL_INDEXING_FAILED` (`RagIngestionJobWorker`). Riesgo de que un consumidor espere el nombre
equivocado.

### 7.12 🟡 Colisión de numeración de migración V142 (medio)

`V142__rag_lexical_index.sql` (rama `feature/ep09-rag-sin-ia`) colisiona con
`V142__rag_support_policy_calibrated_defaults.sql` (rama `feature/rag-support-policy-default`). Ya está
documentado que debe renumerarse a V145 antes del merge; con el default `0.818` **ya sembrado en el server**,
el orden importa.

### 7.13 🟡 Proveedor `fake` presente junto al real (bajo/informativo)

`ai_call_log` muestra llamadas a `fake-socratic-v1`, `fake-evaluator-v1` y `fake-generator` mezcladas con las
reales (perfil `dev`). Puede enmascarar fallos reales durante una demo.

### 7.14 Informativo — recreación del contenedor

A las 17:28 UTC el contenedor fue recreado (nuevo ID, `RestartCount=0`). Reinicia todos los contadores de
Micrometer en memoria; conviene fijar `StartedAt` y contexto en cualquier tablero/evidencia.

---

## 8. Validación de casos (matriz)

| Caso | Esperado | Observado | Fuente |
|---|---|---|---|
| Ingesta multipart PDF | 2xx + chunks indexados | ✅ 249 chunks, 0 sin vector | `rag_chunks` |
| Ingesta por evento Kafka | Job encolado + `MATERIAL_INDEXED` | ⚠️ multipart sí; evento desviado a DLQ | `event_dead_letter` |
| Emisión `MATERIAL_INDEXED` | Publicado en `llm.events` | ✅ 2/2 publicados | `event_outbox`, logs |
| Consulta al tutor con material | Respuesta con citas | ✅ 14/16 answered; 10 retrievals «used» | métricas |
| Abstención sin respaldo | `INSUFFICIENT_SUPPORT` | 🟡 6 retrievals «empty» (no se inspeccionó el estado de respuesta) | métricas |
| Guardrail off-topic | Bloqueo | ✅ 1 blocked (`off_topic`) | métricas |
| Embeddings reales ONNX | 768 dims, modelo e5 | ✅ todos los chunks con `onnx-local` | `rag_chunks` |
| Timeout de proveedor | Degradación controlada | ⚠️ TUTOR 1 timeout + 1 error; MODERATOR 2 timeout | `ai_call_log` |
| Benchmark de calidad | KPIs de la épica | ✅ recall@3=1,0 / cruces=0 (1 corrida); ❌ 2 corridas fallidas | `rag_benchmark_runs` |
| OCR de imágenes | Texto extraído | ⚪ No ejercitado (0 materiales de imagen) | — |
| LINK/VIDEO | Encolado si flag on | ⚪ No ejercitado (flags por defecto `false`) | — |
| Failover de proveedor | Cambio de proveedor | ⚪ No ejercitado (1 `exhausted`, 1 `stopped` en tutor) | métricas |
| Idempotencia de consumo | Duplicado descartado | ✅ `kafka_consumed_events` con 40 reservas | tabla |

> Los casos ⚪ **no se ejercitaron** porque su validación exige publicar eventos o subir material (escritura),
> fuera del modo solo-lectura de esta auditoría. Se proponen como tareas E2E en §9.

---

## 9. Estrategias de optimización

1. **Ingesta por evento confiable:** alertar en cuanto un `courses.events` llega a dead-letter y coordinar con
   Tema 02 el `traceparent`. Hoy la pérdida es invisible.
2. **Embeddings:** el ejecutor de un solo hilo procesa los textos del lote **de a uno**; con lotes de 16 y
   `LLM_ONNX_LOCAL_THREADS=2` la ingesta de 214 chunks tarda 82,9 s. Evaluar paralelizar lotes (varios
   `embedAll` concurrentes) manteniendo el tope de hilos, o subir el lote si el pico de memoria lo permite.
3. **Chunking de tablas:** deduplicar encabezados repetidos y agrupar filas por tabla para bajar de 128
   fragmentos a un número proporcional al contenido.
4. **Caché de retrieval:** ya existe caché in-memory por cohorte+documentos en `RagChatService`; medir su
   `hit rate` y ampliarla por `course_cohort_id`.
5. **Alertas:** activar `docs/05-operacion-y-despliegue/02-observabilidad/alertas/rag-alerts.yml`
   (dead-letter, jobs atascados, versiones `SUCCEEDED` sin activar) y una regla específica de `traceparent`.
6. **Memoria/timeout:** el servicio usa 1,7 GiB de 4 GiB; el timeout de embedding (90 s) es holgado frente a
   185 ms por llamada. Revisar ambos tras paralelizar el embedding.
7. **Observabilidad de consumo:** corregir el `401` del tablero de consumo y los máximos de latencia en 0.
8. **Higiene de datos:** normalizar `page_type`, limpiar métricas de material huérfanas y renumerar la
   migración V142.

---

## 10. Tareas propuestas (formato Taiga)

> Formato del [template de Tarea de Taiga](../../../../07-planificacion-y-trabajo-equipo/10-plantillas/tarea-taiga.md),
> método SMART. Cuelgan de las historias de EP-09. **No se crearon en Taiga**: son propuestas.

### LLM-EP09-T01 — Tolerar/reportar `courses.events` sin `traceparent` (integración con Cursos) **[NUEVA]**

- **Específica:** agregar alerta y contador por evento `courses.events` rechazado por header `traceparent`
  ausente/inválido, y abrir la coordinación con Tema 02 para que lo emita; sin relajar la validación de
  contrato.
- **Medible:** un evento sin `traceparent` incrementa una métrica y dispara alerta (test de alerta en verde);
  el material deja de perderse en silencio.
- **Alcanzable:** ≤ 1 jornada (~4 h), una persona.
- **Relevante:** hoy el material publicado por Cursos no se indexa (8 eventos en dead-letter).
- **Acotada:** Observabilidad / Integración · **Depende de:** — · **Traza:** CA de integración con Cursos.

### LLM-EP09-T02 — Métrica de cola de ingesta derivada del estado real **[NUEVA]**

- **Específica:** reemplazar el contador por transición `llm_rag_ingestion_jobs_total{state}` por un gauge
  calculado desde `rag_ingestion_jobs` (queued/running/failed).
- **Medible:** tras encolar N jobs el gauge refleja N; tras procesarlos, 0.
- **Alcanzable:** ≤ 1 jornada (~4 h), una persona.
- **Relevante:** la métrica actual no refleja la cola y confunde las alertas.
- **Acotada:** Observabilidad · **Depende de:** — · **Traza:** CA6.

### LLM-EP09-T03 — Idempotencia del benchmark del RAG **[NUEVA]**

- **Específica:** evitar corridas duplicadas concurrentes en `POST /api/llm/admin/rag/benchmark/runs`
  (clave de idempotencia por cohorte+corpus o lock).
- **Medible:** dos envíos concurrentes producen una sola corrida.
- **Alcanzable:** ≤ 1 jornada (~4 h), una persona.
- **Relevante:** hay dos corridas idénticas con timestamps iguales.
- **Acotada:** Caso de uso / Contratos · **Depende de:** — · **Traza:** CA4.

### LLM-EP09-T04 — Apagar el material falso multi-cohorte en el servidor **[NUEVA]**

- **Específica:** dejar el generador en producción sin `producer=demo`/`all-cohorts=true`, o restringirlo a
  un entorno de prueba explícito.
- **Medible:** arranque sin el WARN de material demo y sin `fake-generator` en `ai_call_log`.
- **Alcanzable:** ≤ 1 jornada (~2 h), una persona.
- **Relevante:** evita exponer preguntas simuladas a todas las cohortes.
- **Acotada:** Configuración / Despliegue · **Depende de:** — · **Traza:** CA5.

### LLM-EP09-T05 — Corregir la consulta `ai_enabled` a Cursos (401) **[NUEVA]**

- **Específica:** revisar token/scope de `GatewayCourseAiEnabledClient` y su degradación ante 401.
- **Medible:** consulta `ai_enabled` por curso responde 2xx en el servidor.
- **Alcanzable:** ≤ 1 jornada (~4 h), una persona.
- **Relevante:** la política de IA por curso hoy no se verifica.
- **Acotada:** Integración / Seguridad · **Depende de:** T01 · **Traza:** CA6.

### LLM-EP09-T06 — Reducir la sobrefragmentación de tablas **[NUEVA]**

- **Específica:** deduplicar encabezados y agrupar filas por tabla en la extracción de tablas PDF.
- **Medible:** un PDF tabular de referencia genera un número de chunks proporcional a su contenido.
- **Alcanzable:** ≤ 1 jornada (~4 h), una persona.
- **Relevante:** mejora calidad y baja el costo de embeddings.
- **Acotada:** Dominio / Adaptadores · **Depende de:** — · **Traza:** CA2.

### LLM-EP09-T07 — E2E automatizado de eventos del RAG (Kafka) en el servidor **[NUEVA]**

- **Específica:** script/reporte que publique `COURSE_MATERIAL_PUBLISHED` con headers válidos y verifique el
  `MATERIAL_INDEXED` y el estado del job, más el caso negativo sin `traceparent`.
- **Medible:** el E2E pasa (positivo) y evidencia el dead-letter (negativo).
- **Alcanzable:** ≤ 1 jornada (~4 h), una persona.
- **Relevante:** hoy el camino por evento no está demostrado en producción.
- **Acotada:** Prueba E2E · **Depende de:** T01 · **Traza:** CA1, CA4.

### LLM-EP09-T08 — Corregir máximos de latencia del gateway en 0 **[NUEVA]**

- **Específica:** configurar la publicación de `latency_seconds_max` y `routing_duration_seconds_max`.
- **Medible:** `_max` refleja el pico real tras una invocación.
- **Acotada:** Observabilidad · **Depende de:** — · **Traza:** CA6.

### LLM-EP09-T09 — Normalizar `page_type` y limpiar métricas de material huérfanas **[NUEVA]**

- **Específica:** usar `NULL`/`TEXT` en vez de `''` y expirar los gauges de material que ya no existe.
- **Medible:** no quedan `page_type=''` ni gauges de `materialId` inexistente.
- **Acotada:** Persistencia / Observabilidad · **Depende de:** — · **Traza:** CA4.

### LLM-EP09-T10 — Alinear el nombre del evento de fallo con el AsyncAPI **[NUEVA]**

- **Específica:** unificar `COURSE_MATERIAL_INGESTION_FAILED` (AsyncAPI) con `MATERIAL_INDEXING_FAILED`
  (código y contrato bilateral).
- **Medible:** el AsyncAPI y el código usan el mismo `event_type`.
- **Acotada:** Contratos · **Depende de:** — · **Traza:** CA de contrato.

### LLM-EP09-T11 — Renumerar la migración V142 antes del merge **[NUEVA]**

- **Específica:** mover `V142__rag_support_policy_calibrated_defaults.sql` al siguiente número libre (V145).
- **Medible:** Flyway aplica en orden sin colisión de versión.
- **Acotada:** Persistencia / Migración · **Depende de:** — · **Traza:** CA4.

### LLM-EP09-T12 — Reinicio del servicio y observabilidad de contadores **[NUEVA]**

- **Específica:** documentar/etiquetar el `StartedAt` en dashboards y alertar si el servicio reinicia
  (los contadores de Micrometer se reinician).
- **Medible:** alerta ante recreación del contenedor; dashboard muestra la hora de arranque.
- **Acotada:** Observabilidad / DevOps · **Depende de:** — · **Traza:** CA6.

---

## Anexo — Comandos de solo lectura usados (reproducibles)

```bash
# estado del RAG
sh ~/llm-service/rag-estado.sh
# métricas e health (puerto de gestión)
curl -s http://localhost:8085/actuator/health
curl -s http://localhost:8085/actuator/prometheus | grep -E '^llm_(rag|tutor|gateway)'
# base (ejemplos)
docker exec tpi-llm-postgres psql -U llm -d llm -c \
  "select embedding_model, page_type, count(*), count(embedding) from llm.rag_chunks group by 1,2"
docker exec tpi-llm-postgres psql -U llm -d llm -c \
  "select source_topic, reason, count(*) from llm.event_dead_letter group by 1,2"
docker exec tpi-llm-postgres psql -U llm -d llm -c \
  "select function_key, provider, model, count(*), sum(input_tokens), sum(output_tokens), round(sum(cost_usd)::numeric,4) from llm.ai_call_log group by 1,2,3 order by 4 desc"
```

> Los E2E que **publican** eventos (`e2e-evaluador.sh`, `e2e-tutor-rag.sh`) **no** se ejecutaron: quedan como
> insumo de la tarea T07.
