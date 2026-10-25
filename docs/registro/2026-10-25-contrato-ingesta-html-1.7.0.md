# Contrato de ingesta de material v1.7.0 — HTML como archivo FILE

> **Fecha:** 2026-10-25
> **Contratos afectados:**
> [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml)
> (bilateral, v1.6.0 → **v1.7.0**) y
> [`llm-service.asyncapi.yaml`](../contracts/llm-service.asyncapi.yaml) (principal, v9.15.0 → **v9.16.0**;
> 9.15.0 quedó ocupado por el cambio del evaluador sin IA al integrar `develop`).
> **Issue:** [#230](https://github.com/2026-P4-BE/tpi-course/issues/230) (Cursos ya clasifica un
> `.html`/`.htm` como `text/html`; falta agregarlo a `INDEXABLE_TYPES`).

## Qué decía antes

El contrato v1.6.0 admitía en `media_type`: PDF, Word, Excel y PowerPoint (legacy y OOXML), CSV, TXT,
Markdown, PNG, JPG y WEBP. Cursos ya clasificaba un `.html`/`.htm` como `text/html`, pero llm-service lo
rechazaba con `UNSUPPORTED_MEDIA_TYPE` porque no estaba en la allowlist.

## Por qué se modifica

Docentes necesitan publicar una página HTML como material teórico y que el tutor responda sobre su
contenido citando la sección. El formato no requiere campos nuevos: usa la misma rama `FILE` que PDF o
Markdown, con `object`, `content_hash`, `size_bytes`, `media_type` y `file_name`.

## Qué dice ahora

1. **`media_type`** suma `text/html` para un `.html`/`.htm` subido como `FILE`.
2. **Tope:** el mismo de 20 MB del contrato; no hay configuración nueva.
3. **Integridad:** HTML no tiene firma binaria, así que lo protegen el SHA-256 declarado y el control
   de tamaño, igual que CSV, TXT y Markdown.
4. **Extracción:** texto principal de `article` → `main` → `body`; se descarta ruido, contenido oculto
   y fragmentos no textuales; se conservan `<pre>` y tablas; se parte por `h1..h6` en secciones
   citables con la pila de encabezados como título. El filtro de `display:none`/`visibility:hidden` es
   best-effort: solo mira estilos inline, no hojas de estilo externas ni clases CSS.
5. **Fallos:** un HTML sin texto útil termina en `MATERIAL_INDEXING_FAILED` con
   `QUALITY_CHECK_FAILED`, de forma permanente y sin reintentos. Un hash distinto sigue siendo
   `HASH_MISMATCH`.
6. **Fuera de alcance:** HTML dentro de `REPOSITORY`, el endpoint interno `POST /rag/documents`,
   OCR de imágenes embebidas y cualquier render del HTML (eso queda en Cursos).

## Compatibilidad

- Un emisor que hoy manda los trece tipos anteriores sigue validando sin cambios.
- No se agregan campos, reglas condicionales ni códigos de `failure_reason`.
- Canales, keys, envelope, headers y eventos de resultado no cambian.
- El cambio es aditivo: aceptar `text/html` es inofensivo aunque Cursos todavía no lo publique.

## Pendiente de coordinación

- **G0.2:** Cursos debe agregar `text/html` a `CourseContent.INDEXABLE_TYPES`. `FileKind` ya lo
  clasifica, pero sin ese cambio el `confirm` no publica el evento y el E2E no puede cerrar.
- **G0.3:** el fix C-1 de #229 sigue siendo necesario para el E2E; no es código de llm-service.
- **G0.4/G0.5:** D2 (filtro de ocultos compartido con LINK) y D3 (estilos inline best-effort) están
  implementadas según el default propuesto. Requieren confirmación formal antes de considerar que
  LINK no cambia de comportamiento.

## Código alineado

- `SupportedMediaTypes`: `HTML` entra en `TEXT` y en `ALL`; `isHtml` distingue la rama.
- `DocumentUploadValidator`: HTML se saltea la validación de firma binaria como texto.
- `HtmlDocumentExtractionPort` / `HtmlDocumentExtractionAdapter`: extracción Jsoup en secciones.
- `HtmlTextExtractor`: criterio único de limpieza para LINK y FILE HTML.
- `RagIngestionJobWorker`: rutea `text/html` al extractor y convierte un resultado vacío en
  `QUALITY_CHECK_FAILED`.
- Sin migración: `rag_ingestion_jobs.media_type` ya es `VARCHAR(255)` sin `CHECK`.
