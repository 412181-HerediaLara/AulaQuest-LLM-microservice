# Spec — RAG multiformato: indexado, embeddings y calibración de respaldo

> Especificación de implementación (engineering spec) de la rama
> `fix/rag-integracion-multiformato-y-calibracion` (EP-09). No crea migraciones ni dependencias
> por sí sola; los números Flyway y las decisiones de datos se acuerdan aparte.

## 1. Metadatos

- **Tipo:** especificación de implementación.
- **Servicio:** `llm-service` (Tema 07).
- **Épica / historias:** EP-09 · `LLM-EP09-H05` (#3964, ingesta/indexado) ·
  `LLM-EP09-H04` (#3955, política de respaldo) · `LLM-EP09-H08` (#3999, abstención/calibración).
- **Rama:** `fix/rag-integracion-multiformato-y-calibracion` (base `origin/develop`).
- **Migración:** **ninguna en esta rama.** El default calibrado de la política de respaldo
  (`V145__rag_support_policy_calibrated_defaults.sql`) vive en `feature/rag-support-policy-default`
  (PR #200, ver §6).
- **Contratos:** `material-ingestion.asyncapi.yaml` v1.4.0 y `llm-service.openapi.yaml` —
  **no se modifican por esta rama**.
- **Estado:** propuesta aprobada para implementación.

## 2. Contexto y motivación

La ingesta `FILE` multiformato ya funciona en develop (PDF, Office legacy/OOXML, CSV, TXT,
PNG/JPEG/WEBP por OCR) y el embedding es texto puro y agnóstico del formato. Quedan brechas en la
**consulta** (embeddings reales apagados por defecto) y en la **calidad del indexado no-PDF**,
además de que LINK/VIDEO están implementados en dominio/worker pero son inalcanzables en producción
(el listener los manda a dead-letter y el contrato los marca `x-proposed-values`). Esta spec cierra
esas brechas sin tocar contratos y deja el soporte LINK/VIDEO **preparado tras flag apagado**.

## 3. Alcance

**Incluye**

- A. Embeddings reales (ONNX) por defecto en el despliegue + verificaciones de reindexado.
- B. Re-calibración de la política de respaldo con el eje `min_chunks` y prueba del tutor.
- C. LINK/VIDEO **preparados tras flag apagado**, con unit/IT, sin activar ni tocar contrato.
- D. Enriquecimiento de extracción no-PDF (figura de imágenes; tablas/chunking de Office/CSV).
- E. ITs multiformato.

**Fuera de alcance (explícito)**

- Cambios en `docs/contracts/**` (AsyncAPI/OpenAPI) — **cero**.
- Crear la migración del default de la política de respaldo (vive en otra rama, ver §6).
- Activación de LINK/VIDEO en producción (espera confirmación de Cursos).
- Embeddings multimodales (píxeles/audio) y cambio de la dimensión fija **768**.
- ASR propio de video; OCR de imágenes embebidas en Office (futuro).
- Raspado de LINK a profundidad > 0, render de JS, reinterpretar LINK como PDF/Office.

## 4. Decisiones y supuestos

| # | Decisión |
|---|---|
| D1 | El default calibrado de la política **no se reimplementa acá**: ya existe en `feature/rag-support-policy-default` (`V145`, PR #200), con guarda `updated_by_user_id IS NULL`. |
| D2 | `min_chunks=2` no fue el de la corrida previa (usó 1) → **re-calibrar** midiendo el eje `min_chunks`. |
| D3 | `0.818` no está en la grilla (0.81→9/10, 0.82→10/10) → **medirlo**, no interpolar. |
| D4 | El embedding es texto puro: sin rama por formato. |
| D5 | LINK/VIDEO se implementan tras flag apagado; contrato sin cambios (gate con Cursos queda pendiente). |
| D6 | El lab (dev/test con `FakeEmbeddingAdapter`) mantiene `-1 / 8 / 1`. |
| D7 | No se editan `AGENTS.md`/`CLAUDE.md` ni reglas/umbrales de calidad. |
| D8 | Prueba del tutor = `scripts/smoke-tutor-desplegado.sh`. |
| D9 | Si alguna vez hace falta una migración, el número se toma con el preflight al momento de migrar: `V142` ya está en `develop` (`rag_lexical_index`) y `V145` la usa la rama de soporte (PR #200). |

## 5. Diseño por área

### 5.A · Embeddings reales por defecto

**Cambios**

1. `application.yml` **sigue con `LLM_ONNX_LOCAL_ENABLED:false`** (dev/test con `FakeEmbeddingAdapter`;
   CI intacto).
2. `compose.server.yaml`: `LLM_ONNX_LOCAL_ENABLED: "${LLM_ONNX_LOCAL_ENABLED:-true}"` con el modelo
   montado read-only (`LLM_ONNX_MODEL_DIR → /models/multilingual-e5-base`).
3. `.env.example`: se documenta que el server enciende ONNX por defecto y que el modelo debe estar
   montado; la variable queda sin definir para usar ese default.
4. **Fail-fast**: al habilitar ONNX, el modelo se carga al arrancar; un archivo faltante **falla el
   arranque**, no la primera pregunta (`OnnxTextEmbedder`). La dimensión se valida en
   `EmbeddingInvocationService` (`EXPECTED_DIMENSIONS = 768`).
5. Verificar la semilla del deployment `embedding` (global + override por curso, ADR-027) →
   `onnx-local:multilingual-e5-base`.
6. Dejar correr `RagReindexWorker`; monitorear `pending_reindex_chunks` y
   `count(*) from llm.rag_chunks where embedding is null` antes/después.

**Verificación:** `RagIngestionJobStatesIT`, `RagShadowIndexingFlowIT` + conteos de reindexado.

### 5.B · Calibración de la política de respaldo y prueba del tutor

> El **default calibrado y su migración** no se tocan acá: los cubre `feature/rag-support-policy-default`.

- **Re-calibración obligatoria (D2/D3):** correr `RagQualityCalibrationIT` (ONNX real) generando la
  tabla para `min_score ∈ grilla × min_chunks ∈ {1,2}`, midiendo explícitamente `0.818` y
  `min_chunks=2`. `calibracion-umbral.md` se **regenera por el IT**, no se edita a mano.
  Confirmar `recall@3 ≥ 85 %` y abstenciones.
- **Alinear el benchmark:** hoy `ExecuteBenchmarkRequest.DEFAULT_MIN_CHUNKS = 1` está hardcodeado y
  puede medir una política distinta a la de prod; el runner debe **heredar por defecto la política
  activa** (`RagSupportSettingsRepository`) cuando no se pasan parámetros.
- **Prueba del tutor (D8):**

  ```bash
  COHORT=<uuid-con-documentos> MGMT_URL=http://<host>:8087 \
    BASE_URL=http://llm-service:8084 bash scripts/smoke-tutor-desplegado.sh
  ```

  Verificar casos 1/4/7/8 y `llm_tutor_retrievals_total` (antes/después).

### 5.C · LINK/VIDEO — preparados tras flag apagado (sin contrato)

**Cambios**

1. **Flags de aceptación** (default `false`): `llm.rag.sources.link-enabled=false` y
   `llm.rag.sources.video-enabled=false` (env `LLM_RAG_SOURCES_LINK_ENABLED` /
   `LLM_RAG_SOURCES_VIDEO_ENABLED`). Se conserva `llm.rag.video.enabled` como permiso de
   procesamiento del worker.
2. `CourseMaterialListener`: resuelve `source_type`; con el flag **apagado** → dead-letter (idéntico
   a producción); con el flag **prendido** → valida `url` y construye `RagIngestionJob.Source` con
   el `SourceType` correcto (LINK/VIDEO) y el `transcript_url` opcional del VIDEO.
3. El **worker y el dominio ya soportan LINK/VIDEO** (`RagIngestionJobWorker.extract`); no requieren
   cambios para habilitarse.
4. **Unit/IT** cubriendo el camino con el flag apagado (DLQ) y encendido (encolado con tipo y url).
5. **NO** se edita el AsyncAPI: `source_type` permanece `x-proposed-values: [LINK, VIDEO]`.

**Nota de gate:** activar en prod requiere confirmación de Cursos + bump de contrato (fuera de esta
rama).

### 5.D · Enriquecimiento de extracción no-PDF

| Formato | Cambio |
|---|---|
| Imágenes (PNG/JPEG/WEBP) | Persistir `image_ref` + `page_type = FIGURE` en el chunk de OCR |
| Office (XLS/XLSX) | Tablas estructuradas + `page_type = TABLE` |
| CSV | Chunking con conciencia de filas/cabecera |
| Office embebidas | OCR de imágenes embebidas (futuro) |
| VIDEO | ASR propio (futuro) |

**Restricción técnica:** `RagVisualIndexer.append{Diagram,Table,Ocr}Chunks` corre sólo sobre PDF
(`SupportedMediaTypes.pdfOnly()`). Se introduce **despacho por formato** para no tocar el path PDF;
primero imágenes (`page_type=FIGURE`, sin extracción de binarios), después Office/CSV.

### 5.E · Pruebas e ITs

- `RagMultiFormatIngestionIT` (.pptx → `MATERIAL_INDEXED`).
- `RagImageOcrIngestionIT` (.png/.webp con texto → OCR → `MATERIAL_INDEXED`).
- `RagImageWithoutTextIT` (imagen sin texto → `MATERIAL_INDEXING_FAILED`/`QUALITY_CHECK_FAILED`).
- Unit/IT de LINK/VIDEO tras flag.
- Test de regresión de PDF para el visual indexer.
- Cobertura ≥ 90 %.

## 6. Persistencia y migraciones

- **Esta rama no agrega migraciones.** El default calibrado de la política de respaldo lo aporta
  `feature/rag-support-policy-default` (PR #200) con `V145__rag_support_policy_calibrated_defaults.sql`,
  ya renumerada después de que `feature/ep09-rag-sin-ia` mergeara `V142__rag_lexical_index.sql`.
- Enriquecimiento (D) y LINK/VIDEO (C) usan columnas existentes (`image_ref`, `page_type`,
  `source_type`, `url`, `transcript_url`): no hay DDL.
- Referencias: V56 (settings), V58 (embedding_model), V59 (source_type/url/transcript_url),
  V89 (descriptor de material), V141 (media_type).

## 7. Contrato

- **Sin cambios.** No se modifica `llm-service-courses-service-material-ingestion.asyncapi.yaml` ni
  `llm-service.openapi.yaml`.
- LINK/VIDEO permanecen `x-proposed-values` y en dead-letter en producción (flag apagado).
- El desbloqueo futuro (bump de contrato + `flag=true`) es trabajo posterior, habilitado por el
  código ya preparado en §5.C.

## 8. Observabilidad

- Métrica/log de **chunks con embedding del modelo activo vs total** y `pending_reindex_chunks`.
- **WARN** cuando una búsqueda devuelve 0 resultados y existen chunks de otro modelo (hoy el filtro
  por `ACTIVE_EMBEDDING_MODEL` es silencioso).
- `llm_tutor_retrievals_total` en la prueba del tutor.
- Métricas existentes de ingesta (`MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED`).

## 9. Plan de tareas

| ID | Área | Tarea | Depende |
|---|---|---|---|
| T0 | — | Borrar worktree/rama `fix/integrar-modelo-onnx` | — |
| T5 | A | ONNX default `true` en server + `.env.example` | T0 |
| T6 | A | Verificar semilla deployment embedding + observabilidad reindex | T5 |
| T1 | B | Re-calibrar (0.818 × min_chunks) y regenerar doc | T5 |
| T3 | B | `calibracion-umbral.md` + registro | T1 |
| T4 | B | Repetir prueba del tutor (smoke) + evidencia | T1 |
| T8 | C | Prep LINK/VIDEO tras flag + unit/IT | T5 |
| T7 | E | ITs multiformato | T5 |
| T11 | D | Extracción estructurada Office/CSV + figura imágenes | T7 |
| T12 | — | Gate de calidad (§10), docs y PR | todos |

> T2/T3 del default calibrado **no** se ejecutan acá (ver §6).

## 10. Verificación y gate (AGENTS §6.D)

```bash
git diff --check
./mvnw clean compile
./mvnw verify              # tests + Checkstyle + PMD + cobertura
./mvnw jacoco:report       # >= 90 %
```

Baseline: `test -f .code_quality/checkstyle_rules.xml`, `test -f .code_quality/pmd_rules.xml`,
`rg -n "maven-checkstyle-plugin|maven-pmd-plugin" pom.xml`.

**Escenarios E2E**

- A: ingesta real con ONNX → chunk con embedding no nulo → aparece en búsqueda.
- B: aplicar la política y repetir la prueba del tutor; comparar antes/después.
- C: con flag apagado → dead-letter (comportamiento actual); con flag encendido (test) → LINK/VIDEO
  procesados (URL no pública → SSRF bloqueado; video sin subtítulos → fallo controlado).

## 11. Riesgos y rollback

| Riesgo | Mitigación / rollback |
|---|---|
| Colisión de número Flyway | Esta rama no agrega migración; si hiciera falta, el siguiente libre según el preflight (V145 la usa el PR #200) |
| ONNX `true` con modelo ausente → crash-loop | Fail-fast accionable; modelo montado; rollback `LLM_ONNX_LOCAL_ENABLED=false` |
| Habilitar ONNX cambia el modelo | `RagReindexWorker` + observabilidad; rollback = apagar ONNX |
| LINK/VIDEO sin confirmación de Cursos | Flag apagado por defecto; contrato intacto; nada activado |
| `RagVisualIndexer` PDF-only | Despacho por formato + regresión de PDF |
| `0.818/2` abstiene de más | Re-calibrar (T1); rollback = `PUT` a `-1` / revert migración |

## 12. Criterios de aceptación

1. Embeddings reales activos en el despliegue; ingesta produce chunks con vector no nulo.
2. Re-calibración con el triple exacto (recall@3 ≥ 85 %, abstenciones registradas, eje `min_chunks`).
3. Prueba del tutor repetida con evidencia (salida del smoke + `llm_tutor_retrievals_total`).
4. `./mvnw verify` verde y cobertura ≥ 90 %.
5. ITs multiformato presentes y verdes.
6. LINK/VIDEO implementados y testeados **tras flag apagado**, contrato sin modificar.

## 13. Anexos

**A. Endpoints**

- `GET/PUT /api/llm/admin/rag/support-policy`
- `POST /api/llm/admin/rag/benchmark/runs`, `GET /runs/{runId}`, `POST /cases`
- `POST /api/llm/rag/documents` (multipart), `POST /api/llm/tutor/interactions`
- `GET /api/llm/rag/documents/{id}` (`pending_reindex_chunks`)

**B. Config**

- `llm.rag.ocr.enabled` = `LLM_RAG_OCR_ENABLED:false` (server `true`).
- `llm.rag.video.enabled` = `LLM_RAG_VIDEO_ENABLED:true` (se conserva).
- `llm.rag.sources.link-enabled` / `video-enabled` = **nuevos, `false`**.
- `llm.rag.reindex.enabled` = `true` (batch 32, poll 30000).
- `llm.provider.onnx-local.enabled` = `application.yml false` / `compose.server.yaml true`.
- `max-upload-bytes` 26214400 · `presigned-download.max-bytes` 20971520.

**C. Código involucrado**

`domain/rag/{SupportedMediaTypes,FileSignatures,DocumentUploadValidator,SupportPolicy,OutboundUrlGuard,SourceType}.java`;
`application/service/{RagMaterialIndexer,RagVisualIndexer,RagMaterialIngestionService,RagMaterialPrefetcher,EmbeddingInvocationService,RagSupportPolicyService,RagBenchmarkService,RagReindexService}.java`;
`application/worker/{RagIngestionJobWorker,RagReindexWorker}.java`;
`adapter/out/ai/{DeploymentEmbeddingAdapter,FakeEmbeddingAdapter}.java`;
`adapter/out/persistence/{PgVectorStoreAdapter,RagSupportSettingsRepository,JdbcRagReindexStore,FunctionModelConfigRepository}.java`;
`messaging/kafka/consumer/CourseMaterialListener.java`;
`provider-onnx-local/.../OnnxTextEmbedder.java`.

**D. Pruebas relevantes**

`RagQualityCalibrationIT`, `RagIngestionIdempotencyIT`, `RagIngestionJobStatesIT`,
`RagIngestionRetryFlowIT`, `RagShadowIndexingFlowIT`, `RagMaterialResultEventsIT`; unit:
`SupportedMediaTypesTest`, `DocumentUploadValidatorTest`, `RagIngestionJobWorkerTest`,
`CourseMaterialListenerTest`, `RagMaterialIndexerTest`, `OutboundUrlGuardTest`,
`VideoTranscriptExtractionAdapterTest`, `VideoCaptionParserTest`, `Tess4jOcrAdapterTest`,
`TikaDocumentExtractionAdapterTest`, `HtmlExtractionAdapterTest`.

**E. Documentación relacionada**

- `docs/03-capacidades-de-ia/rag-e-ingesta/05-spec-ampliacion-contrato-material.md`
- `docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/{calibracion-umbral,reporte-benchmark,ingesta,ingesta-visual}.md`
- `docs/registro/2026-10-15-contrato-ingesta-material-multiformato.md`
- `docs/registro/2026-10-16-rag-integracion-multiformato-y-calibracion.md`
