# Sincronización del contrato de ingesta de material con Cursos (Tema 02)

Fecha: 2026-10-12. Épica G03 — RAG y consulta de material (HU 3964, LLM-EP09-H05).

## Qué se hizo

Se puso al día el contrato bilateral
`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` (v1.1.0 → v1.2.0)
y se alineó el código con él, tras cerrarse el acuerdo con Tema 02. El contrato es la fuente de
verdad de la ingesta por referencia: `courses.events` (`COURSE_MATERIAL_PUBLISHED`/`_RETIRED`) se
consumen y `llm.events` (`MATERIAL_INDEXED`/`MATERIAL_INDEXING_FAILED`) se publican.

## Qué decía antes / qué dice ahora (contrato)

| Punto | Antes (v1.1.0) | Ahora (v1.2.0) |
|---|---|---|
| Estado de `publishMaterialIndexed` / `publishMaterialIndexingFailed` | `proposed` | `implemented` |
| Header | "MATERIAL_INDEXED y MATERIAL_INDEXING_FAILED siguen propuestos: no se publican todavía" | Los cuatro eventos están implementados |
| Nota de integridad | "La comparación del hash declarado … todavía no está implementada" | Está implementada; si difiere → `HASH_MISMATCH` |
| Descripción de `MaterialIndexedEvent` / `MaterialIndexingFailedEvent` | "PROPUESTO — aún no emitido" | Resultado/fallo terminal publicado por el outbox |
| `size_bytes` máximo | 20971520 (20 MB) | Sin cambios (20 MB) |

No se cambió ningún schema, payload ni key: solo estados, notas y versión.

## Qué decía antes / qué dice ahora (código)

| Punto | Antes | Ahora |
|---|---|---|
| `size_bytes` declarado | no se validaba el tope en el consumidor; el worker cortaba en 25 MB (`llm.rag.max-upload-bytes`) | `CourseMaterialListener` rechaza `size_bytes > 20 971 520` (máximo del contrato) y el evento va a `event_dead_letter` |
| `media_type` | el consumidor solo exigía "no vacío"; un tipo distinto se encolaba y fallaba después | se exige `application/pdf` (const del contrato); un tipo distinto va a `event_dead_letter` |
| Descarga por URL prefirmada | techo de `llm.rag.max-upload-bytes` (25 MB) | nueva propiedad `llm.rag.presigned-download.max-bytes` (20 971 520), acotada al contrato |

Constantes únicas: `DocumentUploadValidator.PDF_MEDIA_TYPE` y
`DocumentUploadValidator.MATERIAL_CONTRACT_MAX_BYTES` (20 971 520).

## Automatización

Se agregó `MaterialIngestionContractConformanceTest`, que **lee el YAML del contrato** y verifica
contra el código/config: estados `implemented`, conjuntos exactos de campos de los payloads de
resultado, el enum de los 8 `failure_reason`, el máximo de `size_bytes`, la const de `media_type`,
las keys (`course_cohort_id`/`material_id`) y que ningún campo de payload esté en camelCase. Si el
contrato y el código se desincronizan, el CI falla.

Se agregaron a `CourseMaterialListenerTest` los casos de rechazo: `size_bytes` sobre el tope, el
borde exacto (20 971 520) aceptado, y `media_type` no PDF.

## Qué no se cambió

- Los schemas, payloads y keys del contrato (ya coincidían con el código).
- El tope global `llm.rag.max-upload-bytes` (25 MB) de las demás rutas de RAG: el límite del
  contrato se aplica solo al flujo de ingesta por referencia.
- El evento `COURSE_ARCHIVED`: no está en este contrato y se gobierna aparte.

## Pendiente

- El contrato narrativo `docs/contracts/equipos/tema-02-cursos-y-matricula.md` y la adenda
  `tema-02-adenda-ingesta-rag-borrador.md` todavía describen la ingesta como propuesta; conviene
  archivarlos o punterizarlos a este contrato.
