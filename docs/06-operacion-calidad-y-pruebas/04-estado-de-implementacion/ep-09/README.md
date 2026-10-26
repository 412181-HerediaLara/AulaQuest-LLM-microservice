# EP-09 · RAG y consulta de material (F3) — estado

> **2026-09-13 — primera vez que EP-09 tiene código en `llm-service`.** Hasta ayer estaba
> "sin código encontrado" (tablero de estado), con la implementación de referencia viviendo solo
> en `demoLLMSpringAi` y documentada como spike en
> [`docs/31-spike-decodificacion-imagenes-y-rag-multifuente.md`](../../../03-capacidades-de-ia/rag-e-ingesta/02-spike-rag-multifuente.md).
> Se portó a pedido explícito, adelantando el trabajo de S14–S16
> ([`35`](../../../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md)) — no existían `docs/historias/ep-09/` todavía; se
> crearon junto con este código (ver [`docs/historias/ep-09/`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/README.md)).

## Índice

| Endpoint / flujo | Código | Estado | Nota |
|---|---|---|---|
| [Ingesta e indexado](ingesta.md) | `RagController` (`/documents`), `RagIngestionService` | 🟡 | Sin embeddings reales; PDF en `BYTEA`, no filesystem ni referencia externa |
| [Ingesta visual (diagramas, tablas, OCR)](ingesta-visual.md) | `RagVisualIndexer`, `Tess4jOcrAdapter`, `PdfBoxTableExtractionAdapter`, `PageClassifier` | 🟢 | Tesseract en la imagen; topes de páginas y de OCR (HU #3989) |
| [Reporte de calidad](calidad.md) | `RagQualityService`, `IngestionQualityEvaluator`, `rag_quality_reports` | 🟢 | `enforce=false` por defecto; OCR truncado → `passed=false` (HU #3989) |
| [Chat con citas](chat.md) | `RagController` (`/chat`), `RagChatService`, `RagQueryGuardrail` | 🟡 | Sin proveedor real de LLM; `state=blocked` heredado sin usar |
| [Calidad del RAG: reporte de la última corrida](reporte-benchmark.md) · [calibración del umbral](calibracion-umbral.md) | `RagBenchmarkService`, `RagBenchmarkReport`, `RagQualityCalibrationIT` (HU #3999) | 🟡 | Corpus sintético a validar con la cátedra; el default de fábrica pasó a `0.818` (V145, [registro](../../../registro/2026-10-16-politica-respaldo-rag-default.md)); el `0,82` del doc sintético es su punto más cercano de grilla |
| [Monitoreo y operación de ingesta](../../../03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md) | `RagController` (`/jobs`, `/documents/{id}/quality-report`, `/documents/{id}/activate`), `RagIngestionJobService`, `RagMetrics` | 🟡 | Interfaz docente en `labs/angular/RAG-interfaz`; dashboards en `docs/05-operacion-y-despliegue/02-observabilidad` |

> 📄 **Auditoría operativa del flujo RAG en el servidor 2 (`mk-luisao-01`):**
> [`informe-flujo-rag-servidor.md`](informe-flujo-rag-servidor.md) (2026-10-16) — flujo end-to-end,
> eventos, rendimiento y consumo, bugs y tareas propuestas en formato Taiga.

## Actualización de la ingesta por referencia (2026-10-11)

La fila histórica de ingesta anterior describe el camino legacy que recibe un PDF y conserva sus bytes
en PostgreSQL. Desde la integración de la US #3964 existe además el camino por referencia autorizada:
el listener recibe el descriptor canónico de Courses, persiste el trabajo y el worker descarga el objeto
mediante una URL GET prefirmada con `PresignedObjectDownloadAdapter`, sujeto a una allowlist de destinos.
El camino legacy por Gateway continúa por compatibilidad.

La cobertura de infraestructura de #7614 ejecuta Garage v2.3.0 real con Testcontainers, sin depender del
Garage persistente de Compose. Verifica bucket, autenticación S3, PDF real, URL prefirmada, bytes
recuperados, key inexistente, límite de descarga y allowlist. No valida todavía comparación de hash,
semántica canónica de fallos, eventos terminales ni outbox: esos comportamientos pertenecen a tareas
separadas y no deben inferirse de esta suite.

El payload de `COURSE_MATERIAL_PUBLISHED` y `COURSE_MATERIAL_RETIRED` usa `snake_case`: por ejemplo,
`course_cohort_id`, `material_id`, `content_hash`, `size_bytes`, `media_type`, `file_name`,
`published_at`, `uploaded_by` y `owner_service`. El listener no acepta aliases camelCase. Esta decisión
abarca el descriptor RAG; el sobre entrante y los headers Kafka conservan por ahora su formato vigente,
cuya coordinación de plataforma sigue separada. El contrato compartido de esos payloads está en
[`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml).

## Qué se portó de `demoLLMSpringAi` y qué no

Mapeo completo en el plan de implementación (`plan.md` de la sesión que hizo este trabajo, no
versionado en el repo) — resumen:

- **Se portó** (reescrito detrás de puertos, no copiado literal): extracción de texto de PDF y
  ofimáticos (Apache Tika sobre PDFBox/POI), chunking con solapamiento, detección/decodificación determinística de diagramas
  (heurística de bounding boxes, **no** el pipeline de visión OpenCV/Tess4J del spike doc 31),
  búsqueda vectorial pgvector, orquestación de prompt con citas de fuente/página, y el
  `GuardrailService` (cooldown, caché, profanidad, spam) — sin duplicar la detección de
  jailbreak, que se delega a `InputGuard` ya existente.
- **No se portó:** el fallback automático a búsqueda en memoria (TF-IDF) que tenía la demo para
  correr sin Postgres — la infraestructura de `llm-service` siempre tiene Postgres+pgvector
  (regla de plataforma), así que esa rama no es código de producción acá. Tampoco se portó el
  almacenamiento en filesystem del PDF (decisión: solo `BYTEA` en `rag_documents`), ni el
  fallback de "modelo lite → modelo full" ante error (acá el modelo activo es una fila de
  `function_model_config`, se cambia administrativamente, mismo criterio que `LLM-S01-H10`).

## Huecos a dejar dicho, no inventado

1. **Decodificación de diagramas es heurística** (bounding boxes + texto vectorial de PDFBox),
   no el pipeline de visión por computadora (OpenCV) que describe el spike
   [`docs/31`](../../../03-capacidades-de-ia/rag-e-ingesta/02-spike-rag-multifuente.md). No presentarlo como
   "detección con IA".
2. **Sin proveedor real de embeddings ni de LLM conectado.** `FakeEmbeddingAdapter` y
   `FakeModelAdapter` son las únicas implementaciones — el chat RAG funciona end-to-end pero con
   datos simulados, no con calidad real de recuperación semántica.
   Proveedor real de embeddings: ver [ADR-023](../../../00-gobierno-y-evolucion/adr/ADR-023-proveedor-de-embeddings-rag.md).
   **2026-10-01 (LLM-EP09-H03):** ya existe `provider-onnx-local` (multilingual-e5-base, 768 dims, en
   proceso) y `DeploymentEmbeddingAdapter` despacha según el despliegue asignado a `embedding`. Se
   probó de punta a punta con el modelo int8 (ingesta + chat con la fuente correcta primera); sigue
   **apagado por defecto** (`LLM_ONNX_LOCAL_ENABLED=false`), sin modelo distribuido en ningún entorno,
   y los chunks ya indexados con el fake no se reindexaron (plan en el ADR). El LLM sigue siendo el fake.
3. **PDF almacenado como `BYTEA`, no como referencia externa.** El catálogo de S15 en `35`
   explícitamente pide "sin binarios en Postgres; hashes y referencias autorizadas" para la
   ingesta visual — esta pasada (alcance de S14, ingesta textual) sí guarda el PDF completo en la
   base como simplificación deliberada, a revisar antes de escalar a producción con archivos
   grandes o múltiples instancias.
4. **Autorización de `/rag/**`** usa un scope M2M propio (`RagGatewayAuthorization`,
   `llm.rag.query`), separado del tutor — decisión tomada al planificar, no derivada de un
   contrato ya acordado con otro equipo. Desde la OpenAPI 4.23.0 la gestión de material
   (documentos, trabajos y versiones) acepta además al docente con su propia sesión del
   Gateway; el chat sigue solo M2M (ver [ingesta.md](ingesta.md#autorización)).
5. **`state=blocked`** del contrato del tutor sigue sin producirse (heredado de
   [`ep-05/interactions.md`](../ep-05/interactions.md)); el chat RAG usa sus propios estados
   `BLOCKED_*`/`UNAVAILABLE`, no reutiliza ese enum.
6. **KPIs de la épica** (`docs/epicas/ep-09.md`: 85% de recuperación correcta, sin recuperación
   cruzada entre cohortes) no se midieron con un corpus real — el aislamiento por cohorte sí está
   codificado y cubierto por test (`RagChatServiceTest.documentsFromAnotherCohortAreNeverAuthorized`),
   pero la métrica de calidad de recuperación no se evaluó contra datos reales de cátedra.

## Tests y cobertura real (medida con jacoco, agregado en esta pasada — no estaba configurado)

`TextChunkerTest`, `FakeEmbeddingAdapterTest`, `EmbeddingInvocationServiceTest` (incluye timeout),
`RagQueryGuardrailTest`, `RagIngestionServiceTest`, `RagChatServiceTest` (aislamiento por cohorte,
`BLOCKED_NO_SOURCE`, idempotencia, caché con dos alumnos distintos), `TikaDocumentExtractionAdapterTest`
y `PdfDiagramDetectionAdapterTest` (PDFs construidos en memoria con PDFBox, sin fixtures externos),
`RagGatewayAuthorizationTest`, `RagControllerTest`. **179 tests corriendo, 0 fallos.**

Cobertura de instrucciones de todo el código nuevo/tocado por este trabajo (EP-05 + EP-09):
**76.2%** (líneas: 77.5%) — por debajo del 95% que exige `AGENTS.md`. El hueco no está repartido
parejo:

| Clase | Cobertura | Por qué |
|---|---:|---|
| `PgVectorStoreAdapter` | **0%** | Necesita Postgres+pgvector real; `FlywaySchemaTest` (Testcontainers) no pudo correr en el entorno de desarrollo de esta sesión (Docker negocia una API vieja, `1.32` vs. mínimo `1.40`) |
| `ConversationRepository` | **0%** | Ídem — JDBC directo, sin mock posible sin una BD real |
| `RagDocumentRepository` | **0%** | Ídem |
| `MessageRepository` | **0%** | Ídem |
| `PdfDiagramDetectionAdapter` | 76.9% | Cubierto el camino principal; faltan ramas de la heurística (filtrado de encabezados repetidos entre páginas, relación de aspecto extrema) |
| `RagChatService` / `TutorInteractionService` | 85–87% | Ramas de guardarraíles/errores menos comunes sin cubrir |
| Resto (`RagController`, `ConversationController`, `RagGatewayAuthorization`, DTOs, records) | 90–100% | — |

**Las cuatro clases en 0% son las que efectivamente hablan con Postgres/pgvector** — representan
709 de las 1231 instrucciones sin cubrir (~58% del hueco total). Sin ellas verificadas, **nada de
EP-09 debería darse por "terminado" end-to-end**: la lógica de negocio está probada a fondo con
mocks, pero la consulta SQL real (`embedding <=> ?`, filtros por `document_id`) nunca se ejecutó
contra una base real en esta sesión. Correr antes de dar esto por cerrado:
```bash
mvn test -Dintegration=true -Dtest=FlywaySchemaTest
```
y, ya con eso funcionando, agregar tests de integración para los cuatro repositorios.

> **2026-10-01 (Taiga #3950) — la tabla de arriba quedó desactualizada.** `FlywaySchemaTest`
> corre (`-Dintegration=true`, 2/2) y desde el 2026-09-26 existen `PgVectorStoreAdapterIT`,
> `RagDocumentRepositoryIT`, `ConversationRepositoryIT` y `MessageRepositoryIT` contra
> Postgres + pgvector reales (Testcontainers, `pgvector/pgvector:pg16`). Se sumaron los casos que
> faltaban: búsqueda con chunks sin vector mezclados, `indexChunks` sin embeddings o con menos
> embeddings que chunks, `documentIds` nulo, `deactivate()` conserva los chunks y filtro por
> `challengeId`. Cobertura medida con jacoco tras `./mvnw verify`: ver el PR de la HU #3942.
> **Bug latente corregido:** `PgVectorStoreAdapter` fallaba con
> `vector must have at least 1 dimension` si recibía un vector vacío, aunque
> `EmbeddingInvocationService.embedBatch` documenta que los tolera (no era alcanzable porque
> `TextChunker` descarta chunks vacíos). Ahora lo guarda como chunk sin vector, igual que `null`
> (`PgVectorStoreAdapterIT.anEmptyVectorIsStoredAsAChunkWithoutVectorInsteadOfFailingTheBatch`).

## Estado de implementación y cobertura (2026-10-06, LLM-EP09-H09 · Taiga #4008)

Historias documentadas en este repo:

| Historia | Alcance | Estado |
|---|---|---|
| LLM-EP09-H01 | Ingesta e indexado de un PDF como fuente de consulta | 🟢 |
| LLM-EP09-H02 | Consulta al tutor con citas de fuente/página y abstención | 🟢 |
| LLM-EP09-H09 | Monitorear la ingesta y operar el material desde la interfaz docente | 🟢 |

Las historias H03–H08 de la épica (embeddings, ingesta visual, calidad, etc.) no tienen ficha
propia en `docs/07-…/historias/ep-09/`; su estado se sigue en el tablero de la épica #339. El
índice de historias quedó sincronizado en
[`docs/07-…/historias/ep-09/README.md`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/README.md).

**Cobertura real medida con Jacoco** (`./mvnw jacoco:report` sobre el bundle `llm-service`):

- Instrucciones: **95.4%** cubiertas (78 611 de 82 368).
- Líneas: **95.3%** cubiertas (16 023 de 16 806).

Cumple el umbral obligatorio del 90% (`AGENTS.md` §6) y las reglas de dominio de RAG
(`domain.rag`, con 90% mínimo por paquete).

## Calidad del RAG (HU #3999)

- **Reporte de la última corrida:** [`reporte-benchmark.md`](reporte-benchmark.md), con fecha,
  commit, los KPIs de la épica (recall@3 ≥ 85 %, 100 % cita o abstención, 0 cruces entre cohortes)
  y las consultas fallidas con su motivo (#4006).
- **Calibración del umbral de abstención:** [`calibracion-umbral.md`](calibracion-umbral.md) (#4005).
- **Default de fábrica (2026-10-16):** la política de respaldo arranca calibrada (`min_score = 0.818`,
  `top_k = 8`, `min_chunks = 2`) con la migración `V145`; el seed de laboratorio la vuelve permisiva
  (`-1 / 8 / 1`) con el proveedor `fake`. El valor canónico es `0.818` (benchmark real), no el `0,82`
  de grilla. Ver [registro](../../../registro/2026-10-16-politica-respaldo-rag-default.md).
- Los dos se regeneran con embeddings reales (modelo ONNX `multilingual-e5-base`, no versionado):

  ```bash
  LLM_ONNX_LOCAL_MODEL_PATH=~/models/multilingual-e5-base/model_quantized.onnx \
  LLM_ONNX_LOCAL_TOKENIZER_PATH=~/models/multilingual-e5-base/tokenizer.json \
  ./mvnw -pl app -am verify -Dtest=NoUnit -Dsurefire.failIfNoSpecifiedTests=false \
    -Dit.test=RagQualityCalibrationIT -Djacoco.skip=true
  ```

  Sin esas variables, `RagQualityCalibrationIT` queda salteado en `./mvnw verify`.
