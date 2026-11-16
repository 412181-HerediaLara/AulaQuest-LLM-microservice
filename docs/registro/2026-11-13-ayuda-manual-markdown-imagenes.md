# Centro de ayuda: manual en Markdown con una captura por paso

Fecha: 2026-11-13. Aditivo en contrato (OpenAPI 4.81.0). Migración V258. Diseño y contrato aprobados el 2026-11-13 (OK #2 y #3); el preflight de ese día dio V258 libre. Diseño en
[`17-sdd-manual-markdown-imagenes.md`](../03-capacidades-de-ia/rag-e-ingesta/17-sdd-manual-markdown-imagenes.md).

## Qué cambia
- `POST /help/manuals` acepta, además del PDF, un paquete ZIP (`manual.md` + `img/*`). Se distingue por la firma de bytes.
  Un manual Markdown responde `202` con `source_format: "MARKDOWN"` y el `report` de publicación.
- El reporte lista las funcionalidades omitidas (`SKIPPED`) y los avisos de imagen (`WARNING`) con código, mensaje y línea.
  Con el manual de prueba: 49 publicadas, 26 omitidas, 9 imágenes.
- Tablas nuevas `help_manual_images` y `help_manual_step_details`; `help_manuals` suma `source_format` y `publish_report`.
- `POST /help/chat` suma `guide` (pasos con imagen y zonas) cuando la respuesta trae el paso a paso y la funcionalidad tiene imágenes.
- `GET /help/features/{n}`: cada paso suma `image` y, si tiene negrita, `rich_text`. `page` vale 0 en un manual Markdown.
- Nuevo `GET /help/step-images/{imageId}/content`: bytes con `ETag`, `304` y caché privada; misma autorización que el chat.
- `GET /help/manuals/{id}/file` devuelve `text/markdown` para un manual Markdown.

## Decisiones
- Un solo archivo ZIP en lugar de una parte multipart por imagen: no depende del tope de partes de Tomcat.
- La negrita se guarda aparte (`rich_text`); el texto indexado queda plano, así embeddings y respuestas no cambian.
- Imágenes en Postgres detrás de un puerto; una imagen repetida en el mismo manual se guarda una vez.
- 404 (y no 403) para una imagen ajena, para no revelar que existe.
- Solo alumno; los demás roles siguen en PDF.

## Verificación
- Prueba de punta a punta: `HelpManualMarkdownEndToEndIT` (subida → `ACTIVE` → `guide` con 9 pasos → detalle con imágenes →
  imagen 200 y 304; funcionalidad sin imágenes sin `guide`).
- Complementan `HelpManualMarkdownUploadIT` y `HelpStepImageAuthorizationIT`.

## Pendiente
- Conversor Docs → paquete, vista previa y visor de imágenes del front.
- Recuperación semántica de una pregunta libre sobre la apariencia (sin número ni título): el ranking elegía otra guía. Hallazgo para S4.
- Encender el Centro de ayuda por manual y desplegar: decisión aparte.
