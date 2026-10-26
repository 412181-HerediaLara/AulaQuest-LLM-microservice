# RAG multiformato: embeddings reales por defecto y LINK/VIDEO listos tras flag

Fecha: 2026-10-16. Épica EP-09 (RAG). Ramas: `fix/rag-integracion-multiformato-y-calibracion`
(esta) y `feature/rag-support-policy-default` (default calibrado, relacionada).

## Decisión anterior

- El proveedor de embeddings ONNX local (`ADR-023`) estaba **apagado por defecto** en el server:
  sin `LLM_ONNX_LOCAL_ENABLED=true` no había vectorización real y el material no quedaba
  consultable.
- `LINK` y `VIDEO` estaban **implementados en dominio y worker** pero eran **inalcanzables**: el
  listener los mandaba a dead-letter y el contrato v1.3.0 los marca `x-proposed-values`.
- El default calibrado de la política de respaldo (`0.818 / 8 / 2`) se estaba por sembrar en
  `feature/rag-support-policy-default` (`V142`).

## Motivo

Cerrar las brechas de **consulta** (embeddings reales) sin tocar contratos, y dejar el soporte de
`LINK`/`VIDEO` **listo para encender** cuando Cursos confirme la ampliación del contrato, sin
re-diseño y sin cambiar el comportamiento por defecto.

## Regla vigente

- **ONNX en el server:** `compose.server.yaml` enciende `LLM_ONNX_LOCAL_ENABLED` por defecto
  (`:-true`); `application.yml` lo deja en `false` para dev/test (proveedor `fake`). Sin el modelo
  montado en `/models/multilingual-e5-base`, el arranque **falla** con mensaje accionable
  (`OnnxTextEmbedder`); la dimensión se valida en `EmbeddingInvocationService` (`768`). Rollback:
  `LLM_ONNX_LOCAL_ENABLED=false`.
- **LINK/VIDEO:** se agregan los flags `llm.rag.sources.link-enabled` y
  `llm.rag.sources.video-enabled` (default `false`). Con el flag **apagado**, el listener manda el
  evento a dead-letter (idéntico a producción); con el flag **prendido**, valida `url` y encola el
  `Source` con el `SourceType` correcto. **No se modifica el contrato**: `source_type` sigue
  `x-proposed-values: [LINK, VIDEO]`. El worker/dominio ya soportan ambos orígenes.
- **Sin migración en esta rama.** El default calibrado lo aporta `feature/rag-support-policy-default`
  (`V142__rag_support_policy_calibrated_defaults.sql`). Esa migración **debe renumerarse** cuando
  `feature/ep09-rag-sin-ia` (que usa `V142__rag_lexical_index.sql`) mergee primero: el próximo
  libre es **V145** (V143/V144 los usa la rama gateway).

## Fuentes

- `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/messaging/kafka/consumer/CourseMaterialListener.java`
- `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/worker/RagIngestionJobWorker.java`
- `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/EmbeddingInvocationService.java`
- `provider-onnx-local/.../OnnxTextEmbedder.java`
- `compose.server.yaml`, `.env.example`, `app/src/main/resources/application.yml`
- `docs/03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md`

## Documentos corregidos

- `docs/03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md`
  (nuevo).
- `compose.server.yaml` (ONNX default `true`), `.env.example` (documentación),
  `application.yml` (flags `llm.rag.sources`).
- Fichas de backlog `tareas/ep-09/{h04,h08,h05}.md` e índice.
- Este registro y su fila en `docs/registro/README.md`.

Documentos **históricos relacionados** (no editados): `ep-09/calibracion-umbral.md`,
`ep-09/reporte-benchmark.md` (autogenerados por `RagQualityCalibrationIT`).

## Responsable

Decisión e implementación: equipo `llm-service` (Tema 07).

## Evidencia

- `CourseMaterialListenerTest` (52 tests, verdes): LINK con flag apagado → dead-letter; LINK/VIDEO
  con flag encendido → encolado con `SourceType` y `url`/`transcript_url`; VIDEO sin `url` →
  dead-letter; `source_type` desconocido → dead-letter.
- **T11:** `RagImageFigureIndexer` marca los chunks de un material de imagen con
  `page_type = FIGURE` y la referencia guardada; `RagVisualIndexerTest` y `RagMaterialIndexerTest`
  verdes.
- **T6:** `RagEmbeddingDiagnostics` avisa cuando una búsqueda queda vacía pero hay fragmentos
  vectorizados con otro modelo; `RagEmbeddingDiagnosticsTest` verde.
- **T7:** `RagMultiFormatIngestionIT` indexa un DOCX y un XLSX por el camino multipart igual que un
  PDF (2/2).
- **Gate (`./mvnw verify`):** 995 tests, **2 fallos** — ambos en `ModerationEndToEndIT`
  (`cae2VerdictWaitsInTheOutboxUntilTheRelayRunsAndIsPublishedOnce`,
  `cae2AFailedSendKeepsTheEventInTheOutboxAndTheNextPassPublishesItOnce`), de EP-08 y **ajenos al
  RAG**: son los mismos fallos preexistentes ya documentados en
  `feature/rag-support-policy-default` (misma base). Todos los ITs del RAG quedan verdes.
- **Checkstyle y PMD:** verdes (0 violaciones; sin tocar reglas, umbrales ni supresiones).
- **Cobertura (`jacoco:report`):** BUNDLE instrucciones **92,67 %** · paquete `domain` **95,42 %** ·
  paquete `domain.rag` **98,23 %** (todas ≥ 90 %).
- **Pendiente y bloqueado por entorno:** T10 (IT E2E de LINK/VIDEO — el `OutboundUrlGuard` es
  PUBLIC_ONLY y no hay red pública/video externo en el host) y los ITs de OCR de imágenes
  (requieren Tesseract, instalado en la imagen del server pero no en el host). T1 (re-calibración) y
  T4 (smoke del tutor) requieren ONNX real y un despliegue con cohorte.
