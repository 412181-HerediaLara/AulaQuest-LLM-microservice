# `POST/GET/DELETE /api/llm/rag/documents/**` — ingesta e indexado de fuentes

- **Estado:** 🟡 Camino completo de subida/indexado/retiro construido; sin embeddings reales
- **Contrato:** [`docs/contracts/llm-service-v1.openapi.yaml`](../../../contracts/llm-service.openapi.yaml)
  (`RagDocument`, `DocumentChunk`, `ImageDetection`, `DiagramDecodeResult`)
- **Historia:** [`docs/historias/ep-09/h01.md`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/h01.md)
- **Código:** `api/RagController`, `application/RagIngestionService`, `domain/rag/*`,
  `infrastructure/rag/{TikaDocumentExtractionAdapter,PdfDiagramDetectionAdapter}`,
  `application/service/RagVisualIndexer` (diagramas, tablas y OCR — ver
  [ingesta-visual.md](ingesta-visual.md)),
  `infrastructure/persistence/{RagDocumentRepository,PgVectorStoreAdapter}`

## Qué hace

Portado de `demoLLMSpringAi/BE/.../controller/RagController.java` (parte de `processAndIndexPdf`)
y sus services de `rag/service/`:

1. **Validación de subida** — PDF y ofimáticos (DOCX/PPTX) por firma binaria, no vacío, hasta
   25MB (`llm.rag.max-upload-bytes`).
2. **Extracción de texto por página** (`TikaDocumentExtractionAdapter`, Apache Tika sobre
   PDFBox/POI) — detecta el formato real y rechaza lo que no esté en la whitelist.
3. **Chunking** (`domain/rag/TextChunker`, puro, sin Spring) — fragmentos de ~1000 caracteres con
   200 de solapamiento, respetando fronteras de oración cuando es posible.
4. **Detección y auto-decodificación de diagramas** (`PdfDiagramDetectionAdapter`) — heurística
   determinística de bounding boxes + texto vectorial de la página (**no** visión por
   computadora); los diagramas decodificados con éxito se agregan como chunks adicionales.
5. **Embeddings por lote** (`EmbeddingInvocationService.embedBatch`, vía `FakeEmbeddingAdapter`
   hoy) — un fragmento sin vector no aborta la indexación completa.
6. **Persistencia** — metadata + `pdf_bytes` en `RagDocumentRepository` (JDBC directo, sin puerto,
   igual que el resto de repos del servicio); chunks + embeddings en `PgVectorStoreAdapter`
   (puerto `VectorStorePort`, implementación pgvector).
7. **Retiro lógico** (`DELETE /documents/{id}`) — `active = false`, conserva historial de
   auditoría; no borra la fila ni sus chunks.
8. **Inspección** — `GET /documents/{id}/chunks`, `GET /documents/{id}/images`,
   `POST /documents/{id}/images/{imageIndex}/decode`, `POST /documents/{id}/diagrams` (indexar
   manualmente un diagrama ya decodificado).

## Qué NO se portó (decisión explícita, no descuido)

- **`FileStorageService`** (guardar el PDF en disco local) — decisión tomada al planificar: solo
  `pdf_bytes` en la tabla, sin filesystem (no multi-instancia-safe). El catálogo de S15 en
  [`35`](../../../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md) de hecho pide lo contrario para la ingesta visual ("sin
  binarios en Postgres") — esta pasada es alcance de S14 (ingesta textual) y prioriza simplicidad
  de despliegue sobre esa recomendación futura; a revisar antes de escalar.
- **`InMemoryRagVectorStore`** (fallback TF-IDF automático sin Postgres) — no es rama de
  producción en `llm-service` (siempre hay pgvector). No se portó ni como test double activo.
- **Pipeline de visión completo (OpenCV)** del spike `docs/31` — la *decodificación* de diagramas
  sigue siendo la heurística de la demo (bounding boxes + texto vectorial). El **OCR** de páginas
  escaneadas sí usa Tess4J/Tesseract (ver [ingesta-visual.md](ingesta-visual.md)).

## Autorización

`RagGatewayAuthorization` (`llm.rag.trusted-service`/`llm.rag.required-scope`) — mismo patrón M2M
que `TutorGatewayAuthorization`/`GoldenSetAuthorization`, con scope propio (`llm.rag.query`) para
no acoplar permisos de RAG (EP-09) a los del tutor (EP-05).

Desde la OpenAPI 4.23.0 la **gestión de material** (`/rag/documents/**`, `/rag/jobs/**` y
`/rag/materials/{content_id}/versions`) entra por `requireMaterialManager()`: el docente con su
propia sesión del Gateway (rol docente o ADMIN) o, como antes, el servicio confiable con scope; el
usuario de workbench sigue por el bypass M2M. La membresía en la cohorte la valida
`CourseAuthorization` contra Cursos en los dos casos. **`POST /rag/chat` sigue siendo solo M2M.**
Registro: [`2026-10-23-rag-docente-y-config-modelos`](../../../registro/2026-10-23-rag-docente-y-config-modelos.md).

## Tests

`TextChunkerTest` (fronteras, solapamiento, descarte de fragmentos cortos),
`FakeEmbeddingAdapterTest` (determinismo, 768 dimensiones), `EmbeddingInvocationServiceTest`
(timeout, validación de dimensión, tolerancia a nulls en lote), `RagIngestionServiceTest`
(validaciones de subida, indexado, diagramas `DESCONOCIDO` no se indexan, retiro de una fuente
inexistente falla). Sin test de integración contra Postgres/pgvector real en esta pasada (ver
`docs/estado-implementacion/ep-09/README.md`).

## Notas de despliegue

- **Tope de descarga prefirmada:** el límite de bytes al descargar el material publicado pasa de
  `LLM_RAG_MAX_UPLOAD_BYTES` (25 MB) a `llm.rag.presigned-download.max-bytes` /
  `LLM_RAG_PRESIGNED_MAX_BYTES` (20 MB por defecto). Un entorno que fijaba `LLM_RAG_MAX_UPLOAD_BYTES`
  **pierde ese valor**: ajustar la variable nueva si hace falta.
- **`media_type` de `COURSE_MATERIAL_PUBLISHED`:** desde el contrato v1.3.0 (2026-10-15) se admiten
  los 12 tipos de `SupportedMediaTypes` (PDF, Office, CSV, TXT, PNG, JPG, WEBP) sin distinguir
  mayúsculas; `size_bytes` ≤ 20 MB. `V141` agranda `rag_ingestion_jobs.media_type` a `VARCHAR(255)`.
  El contrato v1.4.0 (2026-10-17) explicita que LINK/VIDEO siguen propuestos y con los flags apagados.
  Ver [registro](../../../registro/2026-10-15-contrato-ingesta-material-multiformato.md) y
  [registro v1.4.0](../../../registro/2026-10-17-contrato-ingesta-material-v1-4-0.md).
- **VIDEO (YouTube):** `LLM_RAG_SOURCES_VIDEO_ENABLED=true` habilita la ingesta de un link de YouTube;
  la transcripción se obtiene de los captions, así que el contenedor necesita egress. `LLM_RAG_SOURCES_LINK_ENABLED`
  sigue opcional. El `url` de VIDEO se valida contra `youtube.com`/`youtu.be` en el listener y todo
  dead-letter de `courses.events` se cuenta por motivo cerrado (ver
  [registro](../../../registro/2026-10-17-ep09-video-youtube-observabilidad-e2e.md)).
- **Migración `V98__event_outbox_unique_material_result.sql`:** deduplica `llm.event_outbox` y crea un
  índice único parcial. Este PR mergea primero; `#174` renumera su bloque.
