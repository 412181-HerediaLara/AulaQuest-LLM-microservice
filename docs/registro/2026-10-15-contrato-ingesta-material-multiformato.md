# Contrato de ingesta de material multiformato (v1.3.0)

Fecha: 2026-10-15. Épica EP-09 (LLM-EP09-H05). Rama `fix/ep09-ampliar-contrato-rag`.
Spec: [05 — ampliación del contrato de material](../03-capacidades-de-ia/rag-e-ingesta/05-spec-ampliacion-contrato-material.md).

## Por qué

Cursos publica más que PDF. El 2026-10-15 un `.docx` real llegó al server con las cabeceras
correctas y falló al guardarse: su MIME (71 caracteres) no entraba en `rag_ingestion_jobs.media_type`
(`VARCHAR(64)`), y tras los reintentos por defecto el evento se descartó sin quedar en
`event_dead_letter`.

## Qué cambia en el contrato

| Punto | Antes (v1.2.0) | Ahora (v1.3.0) |
|---|---|---|
| `media_type` | `const: application/pdf` | enum de 12 MIME: PDF, Word, Excel y PowerPoint (legacy y OOXML), CSV, TXT, PNG, JPG, WEBP |
| `source_type` | no existía | opcional, `FILE` por defecto; `LINK` y `VIDEO` **propuestos** |
| `url`, `transcript_url` | no existían | propuestos, para LINK/VIDEO |
| Requeridos | todos los del archivo | condicionales: FILE (o sin `source_type`) exige objeto, hash, tamaño, tipo y nombre; LINK/VIDEO exigen `url` |
| Copia del archivo | "llm-service no guarda copia" | copia temporal desde la recepción hasta indexar; se borra al terminar |
| Tope | 20 MB | sin cambios |

El AsyncAPI principal pasa a v9.5.0 con el mismo `CourseMaterialPublishedEvent`. Es compatible
hacia atrás: un evento PDF de v1.2.0 sigue siendo válido.

## Qué cambia en el código

- `SupportedMediaTypes` (dominio) es la única allowlist; `MaterialIngestionContractConformanceTest`
  compara el enum del YAML contra ella.
- `V138` agranda `media_type` a `VARCHAR(255)`.
- `CourseMaterialKafkaConfiguration`: un error de base manda el evento a `event_dead_letter`.
- Office, CSV y TXT se extraen con Tika; las imágenes, por OCR (`OcrPort.recognizeImage`, lector WEBP
  de TwelveMonkeys). Una imagen sin texto termina en `QUALITY_CHECK_FAILED`.
- El material se descarga al recibir el evento y queda en un staging temporal: la URL de Cursos
  (30 min) ya no vence en una cola larga.
- `LLM_ONNX_LOCAL_THREADS` limita solo los embeddings; `compose.server.yaml` deja de necesitar un
  techo de CPU para todo el servicio.

Operación y timeouts del server: [03 — operación y contrato de ingesta §6](../03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md).
