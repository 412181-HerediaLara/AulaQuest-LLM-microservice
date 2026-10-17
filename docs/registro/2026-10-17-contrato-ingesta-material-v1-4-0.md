# Contrato de ingesta de material v1.4.0 (estado explícito de LINK/VIDEO)

Fecha: 2026-10-17. Épica EP-09 (LLM-EP09-H05). Rama: `fix/ep09-rag-correcciones`.

## Decisión anterior

El contrato v1.3.0 (2026-10-15) definía `source_type` con `FILE | LINK | VIDEO` y los campos
`url`/`transcript_url` marcados como propuestos, pero mezclaba la narrativa del archivo (URL
prefirmada, `content_hash`, `size_bytes`, Tika/OCR) con LINK/VIDEO y no dejaba explícito qué lado
estaba pendiente: el texto decía "cuando Cursos los implemente", sin mencionar que llm-service
tampoco los consume. Tampoco fijaba reglas de destino para `url`/`transcript_url` ni aclaraba que
los campos de archivo son exclusivos de `FILE`.

## Motivo

Cerrar la ambigüedad de LINK/VIDEO en el contrato bilateral sin cambiar canales, keys, envelope ni
el enum de `failure_reason`, y espejar el cambio en el AsyncAPI principal. El código ya soporta
LINK/VIDEO detrás de `llm.rag.sources.link-enabled` / `llm.rag.sources.video-enabled` (ambos `false`
por defecto) y el listener los manda a `event_dead_letter`; el contrato debía decirlo.

## Regla vigente

- **Contrato bilateral a v1.4.0** (`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`):
  - `FILE`: implementado de punta a punta.
  - `LINK`/`VIDEO`: **propuestos**, con `x-source-types`, `x-proposed-values` y `x-status: proposed`;
    Tema 02 todavía no los emite y llm-service los manda a dead-letter mientras los flags estén en
    `false`.
  - Requisito condicional nuevo: un `LINK`/`VIDEO` no puede traer `object`, `content_hash`,
    `size_bytes`, `media_type` ni `file_name` (bloque `not` en el `allOf`).
  - `url`/`transcript_url`: `pattern: '^https?://'`, `maxLength: 2048`, destino público (SSRF) y
    no-logging. La verificación de dirección pública la aplica el código (`OutboundUrlGuard`).
  - **`url` de VIDEO restringido a YouTube (IMP-09):** `pattern` condicional para `youtube.com` (o
    subdominio) o `youtu.be`; el listener lo rechaza temprano con
    `COURSE_MATERIAL_PUBLISHED con url de VIDEO fuera de YouTube`.
  - `failure_reason`: LINK/VIDEO usan el mismo enum de ocho códigos; URL inalcanzable →
    `OBJECT_NOT_FOUND`, destino rechazado → `OBJECT_ACCESS_DENIED`, transcripción ausente/ilegible o
    VIDEO deshabilitado → `INVALID_FILE`. Distinguirlos exigiría códigos nuevos (cambio de contrato).
- **AsyncAPI principal a v9.7.0** (`docs/contracts/llm-service.asyncapi.yaml`): espeja el mismo
  `CourseMaterialPublishedEvent` (LINK/VIDEO). El espejo `.skill-hub/` es una publicación del Skill
  Hub y **no se edita**.
- **Compatibilidad:** aditiva para FILE; no cambia canales, keys, envelope ni el enum de
  `failure_reason`.

## Fuentes

- `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`
- `docs/contracts/llm-service.asyncapi.yaml`
- `app/.../messaging/kafka/consumer/CourseMaterialListener.java` (`enqueueExternal`, `rejectExternal`,
  `externalEnabled`), `configuration/RagSourceProperties.java`
- `app/.../domain/rag/{OutboundUrlGuard,NonPublicAddress,MaterialIndexingFailureReason}.java`
- `app/.../infrastructure/rag/{HtmlExtractionAdapter,VideoTranscriptExtractionAdapter}.java`
- `app/.../application/worker/RagIngestionJobWorker.java`

## Documentos corregidos

- `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` (v1.4.0).
- `docs/contracts/llm-service.asyncapi.yaml` (v9.7.0).
- `docs/03-capacidades-de-ia/rag-e-ingesta/05-spec-ampliacion-contrato-material.md` (corrección 5).
- `docs/03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md` (§4 y §6).
- `docs/03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md`.
- `docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/ingesta.md`.
- Este registro y su fila en `docs/registro/README.md`.

## Documentos históricos relacionados

- [`2026-10-15-contrato-ingesta-material-multiformato`](2026-10-15-contrato-ingesta-material-multiformato.md)
  (v1.3.0; no se reescribe).
- [`2026-10-16-rag-integracion-multiformato-y-calibracion`](2026-10-16-rag-integracion-multiformato-y-calibracion.md)
  (LINK/VIDEO tras flag apagado).
- `docs/03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-de-rag.md` §12.7 (propuesta de
  v1.3.0; no se reescribe).

## Responsable

Implementación: equipo `llm-service` (Tema 07). Campos y semántica final de LINK/VIDEO: a confirmar
con Tema 02.

## Evidencia

- `MaterialIngestionContractConformanceTest` (8/8), `CourseMaterialIngestionAsyncApiContractTest` (3/3)
  y `RequestIdAsyncApiContractTest` (218/218): verdes con
  `./mvnw -pl app -am test -Dtest='MaterialIngestionContractConformanceTest,CourseMaterialIngestionAsyncApiContractTest,RequestIdAsyncApiContractTest'`
  (lectura del YAML en vivo).
- `git diff --check` sin errores.
- **Nota de entorno:** correr `./mvnw -pl app test` sin `-am` resuelve `provider-spi` desde
  `~/.m2`, y si ese jar está desactualizado la compilación de tests falla por métodos que sí existen
  en el código. Compilar con `-am` (reactor completo) es lo correcto.

## Pendiente del gate

- `./mvnw verify` y `./mvnw jacoco:report` completos (suite con Testcontainers) quedan para el cierre
  del PR; lo corre una persona junto con el push.
