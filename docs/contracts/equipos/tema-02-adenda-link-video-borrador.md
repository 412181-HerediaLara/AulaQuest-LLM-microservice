# Adenda BORRADOR — LINK y VIDEO en la ingesta de material (Tema 07 ↔ Tema 02)

> **Estado: BORRADOR para la reunión con Tema 02. No es contrato.** No modifica el
> [contrato bilateral de ingesta](llm-service-courses-service-material-ingestion.asyncapi.yaml)
> (v1.4.0) ni el [AsyncAPI principal](../llm-service.asyncapi.yaml) (v9.7.0). Todo lo marcado
> **(a confirmar con Tema 02)** es una propuesta de Tema 07. Cuando se acuerde, se pasa a los
> schemas ejecutables y este archivo se archiva.
>
> - **Fecha:** 2026-10-17
> - **Épica:** EP-09 (RAG).
> - **Decide:** sesión de integración Tema 07 ↔ Tema 02.

## 0. Alcance

El **multiformato FILE ya está implementado** (PDF, Word, Excel, PowerPoint legacy y OOXML, CSV,
TXT, PNG, JPG, WEBP; tope 20 MB) y **no se envía como propuesta**. Esta adenda cubre únicamente los
orígenes **LINK** y **VIDEO**, que hoy están en el contrato como `x-status: proposed` y que
llm-service manda a `event_dead_letter` mientras los flags estén apagados.

llm-service ya tiene el camino implementado detrás de configuración
(`llm.rag.sources.link-enabled` / `video-enabled`, ambos en `false` por defecto); lo que falta es
acordar la emisión desde Cursos y habilitar los flags.

## 1. Campos propuestos (además de los comunes del envelope)

| Campo | Tipo | Oblig. | Para qué lo usa llm-service |
|---|---|---|---|
| `source_type` | `"LINK"` \| `"VIDEO"` | Sí | Elige la extracción. Ausente o `FILE` usa el camino de archivo ya implementado. |
| `url` | string absoluta `http`/`https`, ≤ 2048 | Sí | LINK: página web a extraer. VIDEO: link de YouTube. |
| `transcript_url` | string absoluta `http`/`https`, ≤ 2048 | No | VIDEO: transcripción publicada por Cursos. Si falta, llm-service intenta obtener los subtítulos de YouTube a partir de `url`. |

Reglas ya fijadas en el contrato v1.4.0:

- LINK/VIDEO **no** llevan `object`, `content_hash`, `size_bytes`, `media_type` ni `file_name`
  (son exclusivos de FILE; el schema lo exige con un `not` condicional).
- `url` y `transcript_url` deben resolver a una **dirección pública** (protección SSRF) y no se
  registran en logs.
- **VIDEO** solo admite YouTube: `youtube.com` (o subdominio) o `youtu.be`. Cualquier otro host se
  rechaza temprano y queda en `event_dead_letter` con motivo
  `COURSE_MATERIAL_PUBLISHED con url de VIDEO fuera de YouTube`.

## 2. Ejemplos

**LINK** (página web):

```json
{
  "material_id": "3f1c0f1e-6f2a-4c3b-9a1e-8b2d7c4e5f60",
  "version": 1,
  "source_type": "LINK",
  "url": "https://docs.python.org/es/3/tutorial/controlflow.html",
  "course_cohort_id": "b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e",
  "ownership": { "uploaded_by": "a1b2c3d4-...", "owner_service": "courses-service" },
  "published_at": "2026-10-17T12:00:00Z"
}
```

**VIDEO** (link de YouTube, sin transcripción propia):

```json
{
  "material_id": "9a8b7c6d-5e4f-4321-8a0b-1c2d3e4f5a6b",
  "version": 1,
  "source_type": "VIDEO",
  "url": "https://www.youtube.com/watch?v=XXXXXXXXXXX",
  "course_cohort_id": "b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e",
  "ownership": { "uploaded_by": "a1b2c3d4-...", "owner_service": "courses-service" },
  "published_at": "2026-10-17T12:00:00Z"
}
```

## 3. Preguntas para Tema 02

1. **¿Cursos va a soportar LINK y VIDEO? ¿Con qué plazo?** Si la respuesta es no, se retiran del
   contrato en la próxima revisión.
2. **¿Confirman `source_type` (`LINK` \| `VIDEO`) y el campo `url`** con los nombres y tipos de
   esta adenda?
3. **VIDEO = link de YouTube y `transcript_url` eliminado (ya confirmado).** ¿Confirman que el
   `url` que van a publicar es siempre de YouTube y que no mandarán `transcript_url`? Nota: el
   contrato v1.4.0 todavía admite `transcript_url` como opcional; si la decisión de eliminarlo es
   firme, se quita en la próxima revisión.
4. **¿`media_type` siempre en minúsculas?** El validador del contrato es estricto (enum en
   minúsculas); llm-service tolera mayúsculas, pero conviene cerrar el acuerdo en minúsculas.

## 4. Fuentes

- `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` (v1.4.0).
- `docs/contracts/llm-service.asyncapi.yaml` (v9.7.0, `CourseMaterialPublishedEvent`).
- `app/.../messaging/kafka/consumer/CourseMaterialListener.java` (`enqueueExternal`,
  `rejectExternal`, `isYouTubeUrl`).
- `app/.../infrastructure/rag/{HtmlExtractionAdapter,VideoTranscriptExtractionAdapter}.java`.
