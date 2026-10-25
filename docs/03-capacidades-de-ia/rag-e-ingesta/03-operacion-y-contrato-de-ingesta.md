# Operación y contrato de ingesta del RAG (docente)

> HU #4008 (LLM-EP09-H09) · Monitorear la ingesta y operar el material desde la interfaz docente.
> Esta guía describe cómo leer el estado de los materiales, los trabajos de ingesta y el reporte de
> calidad, y qué hacer cuando algo falla.

---

## 1. Ciclo de vida del material

El material de un curso no aparece indexado "mágicamente": recorre un flujo que nace en Tema 02
(Cursos). La primera versión puede entrar activa; los reemplazos conservan la **activación manual** del docente (Shadow Indexing).

```text
Tema 02 sube/actualiza material
        │
        ▼
Publica evento de material → llm-service encola un trabajo (rag_ingestion_jobs, QUEUED)
        │
        ▼
Worker reclama el trabajo (RUNNING): descarga → extrae texto/páginas → OCR/tablas/figuras
        │
        ▼
Evalúa calidad y persiste rag_quality_reports
        │
        ├─ pasa el umbral ──────────────► indexa chunks en pgvector
        │                                       │
        │                                       ▼
        │                              primera versión activa; reemplazo inactivo
        │                                       │
        └─ no pasa el umbral ► FAILED (reintentable por el docente)
                                                │
                                                ▼
                              Docente revisa el reporte de calidad y ACTIVA la versión
                                                │
                                                ▼
                              El tutor RAG usa el material activo de inmediato
```

**Puntos clave:**

- Al reemplazar material, la indexación crea una **versión nueva inactiva** (`active = false`) para no pisar el
  material vigente. La primera versión puede entrar activa. La cohorte sigue respondiendo con la versión anterior hasta que el docente la
  conmute.
- **Shadow Indexing**: `POST /rag/documents/{id}/activate` activa la versión elegida y, si el
  material tiene `content_id`, desactiva la versión anterior en la misma transacción.
- La calidad se evalúa **antes** de indexar; un material bajo el umbral queda en `FAILED` (no en
  `DEAD_LETTER`) para que sea corregible y reintentable.

---

## 2. Matriz de estados de los trabajos de ingesta

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> RUNNING: worker reclama (SKIP LOCKED)
    RUNNING --> SUCCEEDED: indexado OK
    RUNNING --> FAILED: error recuperable (calidad, timeout transitorio)
    RUNNING --> QUEUED: reintento transitorio (backoff)
    RUNNING --> DEAD_LETTER: error permanente o reintentos agotados
    FAILED --> QUEUED: docente reintenta (POST /jobs/{id}/retry)
    DEAD_LETTER --> QUEUED: docente reintenta WORKER_INTERRUPTED (POST /jobs/{id}/retry)
    DEAD_LETTER --> [*]
    SUCCEEDED --> [*]
```

| Estado | Significado | Acción del docente |
|---|---|---|
| `QUEUED` | Encolado, esperando un worker | Ninguna (esperar) |
| `RUNNING` | En proceso (descarga/extracción/indexado) | Ninguna (esperar) |
| `SUCCEEDED` | Indexado correctamente | Revisar calidad y **activar** si corresponde |
| `FAILED` | Error recuperable; conserva `last_error` | Corregir el material y **Reintentar** |
| `DEAD_LETTER` | Error permanente; reintentos agotados | Contactar a Tema 02 / re-subir material |

---

## 3. Interpretación del reporte de calidad

El reporte (`GET /rag/documents/{id}/quality-report`) resume la legibilidad del material antes de
indexarlo.

| Métrica | Qué significa | Cuándo preocuparse |
|---|---|---|
| `pages` | Total de páginas procesadas | — |
| `chars_per_page_avg` | Promedio de caracteres por página | Muy por debajo de `threshold_value` |
| `non_printable_ratio` | Proporción de caracteres no imprimibles | Cercano o superior al máximo configurado |
| `pages_without_text` | Páginas sin texto recuperable | Cualquier valor `> 0` |
| `threshold_value` | Mínimo de caracteres/página configurado | — |
| `passed` | `true` si cumple todos los umbrales | `false` = rechazado |

**PDF escaneado con baja legibilidad:** si `pages_without_text > 0` o
`chars_per_page_avg < threshold_value`, el documento probablemente es un escaneo sin capa de texto.
Para corregirlo:

1. Re-escanear a mayor resolución (≥ 300 DPI) y sin inclinación.
2. Aplicar OCR antes de subirlo (la ingesta intenta OCR de páginas escaneadas, pero un OCR previo
   bien calibrado mejora el resultado).
3. Revisar que no tenga caracteres "basura" (columnas fusionadas, marcas de agua) que inflan
   `non_printable_ratio`.
4. Volver a subir el material y reintentar el trabajo.

---

## 4. Troubleshooting

| Síntoma | Causa probable | Resolución |
|---|---|---|
| `SOURCE_UNREACHABLE` / `GATEWAY_UNREACHABLE` | El storage de origen, la URL o el Gateway no respondió | Verificar accesibilidad del origen y **Reintentar** |
| `SOURCE_REJECTED` / `GATEWAY_REJECTED` | El origen o el Gateway rechazó la petición (4xx) | Revisar el material y la integración con el origen |
| `TRANSCRIPT_UNAVAILABLE` | El video no expone subtítulos | Subir la transcripción a Cursos o deshabilitar el video |
| `INVALID_SOURCE` | El material no es una fuente indexable | Verificar formato/firma del archivo |
| Caracteres extraños o `non_printable_ratio` alto | PDF corrupto o tabla mal interpretada | Re-exportar el PDF desde la fuente original |
| `pages_without_text > 0` | Escaneo sin OCR | Aplicar OCR (ver §3) y volver a indexar |
| `QUALITY_BELOW_THRESHOLD` | Material bajo el umbral de calidad | Corregir legibilidad y **Reintentar** |
| `OCR_ERROR` | Fallo del motor OCR sobre páginas escaneadas | Reportar a la operación del servicio |
| `DATABASE_ERROR` | Error de persistencia en pgvector o en la base | Reportar; puede requerir reindexado |
| `RETRIES_EXHAUSTED` | Fallo transitorio que agotó los reintentos | Reintentar; si persiste, coordinar con Tema 02 |
| Trabajo `DEAD_LETTER` | Error permanente o reintentos agotados | Coordinar con Tema 02 para re-publicar el material |
| `UNSUPPORTED_MEDIA_TYPE` | El `media_type` declarado no está entre los 12 del contrato (v1.4.0) | Pedir a Cursos un formato admitido (ver §6) |
| `UNSUPPORTED_MEDIA_TYPE` con una imagen | El entorno tiene el OCR apagado (`LLM_RAG_OCR_ENABLED=false`) | Encender el OCR y pedir a Cursos que republique |
| `QUALITY_CHECK_FAILED` con regla `IMAGE_OCR_TIMEOUT` | El OCR de la imagen venció en 2 intentos | Revisar `LLM_RAG_MAX_PROCESSING_MS` o pedir una imagen más chica |
| `INVALID_FILE` | Los bytes no tienen la firma del tipo declarado (p. ej. un `.docx` que en realidad es PDF) | Re-publicar con el `media_type` correcto |
| Imagen en `FAILED` con `QUALITY_CHECK_FAILED` | El OCR no reconoció texto (imagen sin texto, OCR apagado o presupuesto vencido) | Verificar `LLM_RAG_OCR_ENABLED`; si la imagen no tiene texto, no se indexa por diseño |
| Evento en `event_dead_letter` con `COURSE_EVENT_DATA_REJECTED` | La base rechazó un dato del evento (columna, restricción) | Revisar el evento guardado (URL redactada) y corregir el esquema o el emisor |
| `OBJECT_ACCESS_DENIED` con varios materiales en cola | La URL prefirmada venció antes de descargar | Verificar que el volumen de staging exista y se pueda escribir (ver §6) |

---

## 5. Endpoints de la interfaz docente

| Método | Ruta | Uso |
|---|---|---|
| GET | `/api/llm/rag/documents?course_cohort_id=` | Listar materiales indexados |
| GET | `/api/llm/rag/jobs?course_cohort_id=` | Listar trabajos de ingesta |
| GET | `/api/llm/rag/documents/{id}/quality-report` | Ver reporte de calidad |
| POST | `/api/llm/rag/documents/{id}/activate` | Activar versión (Shadow Indexing) |
| POST | `/api/llm/rag/jobs/{id}/retry` | Reintentar un trabajo `FAILED` o `DEAD_LETTER` por `WORKER_INTERRUPTED` |

Todos requieren rol docente sobre la cohorte; un acceso a material de otra cohorte responde 404
(sin revelar existencia).

### Notas de compatibilidad (HU #4008)

- `GET /documents` devuelve las versiones **activas e inactivas** no retiradas (las inactivas son
  las pendientes de activación por Shadow Indexing); antes devolvía solo las activas.
- `RagDocumentView` agrega `filename`, `source_type`, `version`, `created_at` y
  `pending_reindex_chunks`. Los nombres previos `file_name`, `uploaded_at` y `pending_chunks`
  **se siguen emitiendo (deprecados)** hasta que los consumidores migren.
- Las respuestas 404 de `activate`, `retry` y `quality-report` no distinguen entre "no existe" y
  "otra cohorte / sin rol docente"; esos endpoints ya no responden 403.
- La métrica `llm.rag.abstentions` cambia el valor de la etiqueta `reason` de `no_source` a
  `blocked_no_source` (los otros dos valores no cambian): los paneles o alertas que filtren por el
  valor viejo deben actualizarse.
- La alerta `RagWorkerStalled` exige trabajo `RUNNING` **y** ninguna transición terminal en 30
  minutos; una cola ocupada pero sana no la dispara.
- Las series de detalle `llm.rag.ingestion.material.*` llevan `materialId` y `version` para los
  trabajos por referencia. No reemplazan las métricas agregadas `llm.rag.ingestion.*`: ambas se
  exponen en `/actuator/prometheus`.
- Para proteger Prometheus, el detalle admite por instancia hasta **1.000** pares activos durante
  **24 horas** de inactividad. Se configuran con `LLM_RAG_MATERIAL_METRICS_MAX_PAIRS` y
  `LLM_RAG_MATERIAL_METRICS_IDLE_TTL` (`PT24H`); al alcanzar el límite se conserva el agregado y
  se incrementa `llm.rag.ingestion.material.detail.omitted{reason="capacity"}`. La alerta
  `RagMaterialMetricDetailSaturated` y el panel "Capacidad del detalle por material y versión"
  muestran esa condición. Ajustar el límite sólo después de revisar la memoria y la capacidad de
  series de Prometheus.
- Los resultados terminales por referencia son `MATERIAL_INDEXED` o
  `MATERIAL_INDEXING_FAILED`; este último usa solamente los ocho códigos canónicos del contrato.
  Ambos se persisten primero en el outbox con `material_id`, `version`, `course_cohort_id` y la
  correlación en `snake_case`.
- `RagIngestionObservationWorker` compara sólo trabajos terminales por referencia contra el
  outbox. Espera cinco minutos por defecto (`LLM_RAG_INGESTION_OBSERVATION_RESULT_GRACE`) y observa
  las últimas 24 horas (`LLM_RAG_INGESTION_OBSERVATION_LOOKBACK`); excluye trabajos retirados y
  versiones superadas por un resultado posterior. Un evento en outbox sin `published_at` no es un
  resultado ausente: se mide como demora con `LLM_RAG_INGESTION_OBSERVATION_OUTBOX_DELAY`.
- Los gauges `llm.rag.ingestion.observation.*` no llevan etiquetas de material. Cuando detecta una
  ausencia, el worker registra `materialId`, versión, cohorte, `requestId` y `traceparent`; el
  outbox conserva la evidencia. Las alertas `RagMaterialIndexingFailed`,
  `RagMaterialResultMissing`, `RagMaterialResultOutboxDelayed` y
  `RagIngestionObservationUnhealthy` separan fallo terminal, ausencia, demora de Kafka y salud del
  monitor.
- El OCR corre en un pool acotado de 2 hilos; Tesseract es una llamada nativa no interrumpible, así
  que una página que vence por timeout queda sin texto, el reporte de calidad se marca
  `passed=false` (regla `OCR_BUDGET_EXHAUSTED`) y se incrementa `llm.rag.ingestion.ocr.truncated`.

---

## 6. Formatos, descarga al recibir y timeouts del server (contrato v1.7.0)

**Formatos.** `COURSE_MATERIAL_PUBLISHED` admite PDF, Word, Excel y PowerPoint (legacy y OOXML), CSV,
TXT, Markdown, HTML, PNG, JPG y WEBP, con un tope de 20 MB. La lista única vive en
`SupportedMediaTypes` y el test de conformidad la compara con el contrato. Cada tipo se valida por la
firma de sus bytes; CSV, TXT, Markdown y HTML no tienen firma y los protege el SHA-256. Las imágenes
van por OCR; si no tienen texto, no se indexan. Un **HTML** se parsea con Jsoup sin ejecutar scripts ni
resolver recursos: se descarta el ruido (`nav`, `footer`, `aside`, `header`, `form`), el contenido
oculto (`hidden`, `aria-hidden=true`, `display:none`/`visibility:hidden` inline) y los fragmentos no
textuales (`script`, `style`, `noscript`, `template`, `iframe`, `svg`, `canvas`). El filtro de estilos
inline es best-effort: no evalúa hojas de estilo externas ni clases CSS. El texto principal sale de
`article` → `main` → `body`, conserva `<pre>` y las tablas y se parte en secciones citables por
`h1..h6`, igual que Markdown. Un HTML sin texto útil termina en `MATERIAL_INDEXING_FAILED` con
`QUALITY_CHECK_FAILED` (permanente, sin reintentos).
`source_type` LINK y VIDEO están implementados desde el contrato v1.5.0; REPOSITORY desde el v1.6.0.
Los flags `LLM_RAG_SOURCES_LINK_ENABLED` y `LLM_RAG_SOURCES_VIDEO_ENABLED` están en `true` por defecto.
`LLM_RAG_SOURCES_REPOSITORY_ENABLED` queda en `false` hasta que Cursos emita `source_type=REPOSITORY`;
mientras tanto, un `LINK` con host `github.com` se rechaza para no indexar el HTML del repositorio. Un
**VIDEO** solo admite un link de YouTube (`youtube.com` o `youtu.be`); la transcripción se obtiene de
los captions, así que el contenedor necesita egress a YouTube y cualquier otro host se rechaza
temprano. Un **REPOSITORY** es un repositorio público de GitHub con `commit_sha` obligatorio; se
indexan sus archivos en orden determinista (README de la raíz → `docs/**` → ruta) con límites de 200
archivos, 10 MB de texto y 5 MB por archivo. La estructura de carpetas no bloquea la ingesta.
Un refresh de Cursos a un commit nuevo publica `version = n+1`; si se refresca dos veces seguidas
quedan dos versiones encoladas y el indexer descarta la vieja por la guarda de versión activa, pero
sus embeddings ya se pagaron. Se acepta en el MVP y se medirá si el refresh se usa con frecuencia.
Todo dead-letter de `courses.events` (no solo el de `traceparent`) se
cuenta en `llm.rag.ingestion.events.rejected{reason}` y dispara `RagCoursesEventsDeadLettered`.

**Descarga al recibir.** La URL de Cursos vence a los 30 min y el worker procesa de a un material.
Por eso, apenas se confirma el encolado, el archivo se descarga y queda una copia en
`LLM_RAG_STAGING_DIR` (en el server, el volumen `llm-rag-staging`). El worker usa esa copia y
recalcula su SHA-256. La borra al cerrar el trabajo; las copias huérfanas se borran a las 24 h. Si la
descarga anticipada falla, el worker descarga como antes.

La descarga corre en 2 hilos propios con una cola de 16, no en el consumidor de Kafka: una ráfaga de
materiales no frena `courses.events`. Con la cola llena, o con el staging por encima de
`LLM_RAG_STAGING_MAX_TOTAL_MB` (500), no se guarda la copia y descarga el worker. Si el worker cierra
el trabajo mientras se descargaba, la copia se borra enseguida.

**Errores de base.** Si la base rechaza un evento de `courses.events` (por ejemplo, un valor que no
entra en una columna), va a `event_dead_letter` sin reintentos y con la URL redactada. Si la base
está caída, se reintenta sin tope.

**Timeouts y CPU del server** (`compose.server.yaml`, medidos el 2026-10-15):

| Parámetro | Valor | Por qué |
|---|---|---|
| `LLM_ONNX_LOCAL_THREADS` | 2 | Limita solo los embeddings; el resto del servicio no tiene techo de CPU |
| `LLM_RAG_EMBEDDINGTIMEOUTMS` | 90 000 | Un lote de 16 tarda ~19-30 s con ONNX limitado: margen ×3 |
| `LLM_RAG_REINDEX_BATCH_SIZE` | 16 | Con 32, el reindexado entraba justo en el timeout |
| `LLM_TUTOR_RETRIEVAL_TIMEOUT_MS` | 3 000 | Si la búsqueda tarda más (ingesta pesada), el tutor responde sin material |
| `mem_limit` | 4 GiB | Servicio ~0,9 GiB + ONNX ~0,6 GiB (pico medido 1,2 GiB); el resto queda de margen para OCR de imágenes y Office grandes |
| `JAVA_TOOL_OPTIONS` | `-XX:MaxRAMPercentage=50 -XX:G1PeriodicGCInterval=60000` | Heap de ~2 GiB (el resto queda para ONNX y Tesseract, que usan memoria nativa); tras 1 min sin actividad Java devuelve la memoria que no usa |

La estabilización interna y sus límites están en [cierre técnico RAG](../../06-operacion-calidad-y-pruebas/rag-cierre-tecnico.md) y el [handoff compatible](../../contracts/equipos/rag-estabilizacion-handoff.md).
