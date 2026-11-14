# SDD — Manual de ayuda en Markdown con una captura por paso

> **Estado:** IMPLEMENTADO en la rama `feature/help-manual-markdown`. **Fecha:** 2026-11-13 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`12-sdd-rag-manuales-ayuda.md`](12-sdd-rag-manuales-ayuda.md) y
> [`16-sdd-rutas-de-pantalla-centro-de-ayuda.md`](16-sdd-rutas-de-pantalla-centro-de-ayuda.md).
> **Aprobado:** diseño y contrato (OK #2 y #3 del 2026-11-13). La migración `V258` (§4) y OpenAPI 4.81.0 (§6) son los vigentes en el repo; el preflight del 2026-11-13 dio `V258` libre.
> **Consumidor:** frontend (pantalla de manuales, chat de ayuda y Centro de ayuda).
> **Alcance de contenido:** solo el manual de alumno (audiencia `STUDENT`). Los otros roles siguen en PDF.

## 1. Problema

El manual de ayuda entra hoy como PDF: sin capturas, sin la negrita del texto original y con una
respuesta del chat que corta el paso a paso. El contenido se mantiene en Google Docs, con una captura
por paso y las zonas a resaltar. Hace falta un camino Docs → paquete → ingesta que conserve las
imágenes y las muestre junto a cada paso, sin tocar el camino del PDF.

## 2. Circuito completo

```
Google Docs (export HTML + imágenes)
   │  pantalla de admin del front: convierte a Markdown canónico y a WebP, arma el ZIP
   ▼
paquete ZIP  ── manual.md + img/<id>.webp
   │  POST /api/llm/v1/help/manuals   (partes: file, audience)
   ▼
HelpManualPackageReader      valida el ZIP (tamaños, nombres, formatos)      → 400 / 413
HelpMarkdownManualReader     portada, funcionalidades, pasos, imágenes, zonas → 400 / reporte
   ▼
registro en INDEXING con el reporte  → responde 202
   │  segundo plano: embeddings de los apartados
   ▼
ACTIVE | FAILED     el manual anterior de la audiencia se borra y sus imágenes con él
   ▼
chat (`guide`), `GET /help/features/{n}` y `GET /help/step-images/{id}/content`
```

El tipo de archivo se decide por la firma de bytes (`%PDF`, o `PK\x03\x04` / `PK\x05\x06` para un ZIP), no por el nombre ni por
el `Content-Type`. `POST /help/manuals` sigue recibiendo **dos partes** (`file`, `audience`): un
multipart con una parte por imagen dependería del tope de partes de cada versión de Tomcat.

## 3. Formato del paquete y del Markdown

### 3.1 Paquete ZIP

```
manual.md          obligatorio, UTF-8, saltos LF (un BOM inicial se quita)
img/001.webp       0 a N imágenes; nombre img/<id>.(webp|png|jpg|jpeg), <id> de 1 a 40 [A-Za-z0-9_-]
```

Rechazos (todos `ProblemDetail`, código `VALIDATION_ERROR`):

| Regla | Respuesta |
|---|---|
| El archivo supera 25 MB (`llm.help.manuals.max-file-size-bytes`) | 413 |
| Descomprimido supera ese tope, o más de 1000 entradas | 400 |
| Vacío, no es ZIP o es ilegible | 400 |
| Nombre con `..`, ruta absoluta, `\` o letra de unidad | 400 |
| Falta `manual.md` o no es UTF-8 | 400 |
| Trae `.html`/`.htm` (exportación de Docs sin convertir) | 400, con mensaje que lo explica |
| Entrada que no es `manual.md` ni `img/...` | 400, nombrando la entrada |
| La portada no declara una única audiencia, o no es la elegida | 400 |
| Ninguna funcionalidad publicable | 400 |

### 3.2 Markdown canónico

Contrato completo: `help-manual-package.md` del problema. Resumen:

- **Portada:** primera línea con `MANUAL DE AYUDA PARA <audiencia>` o `MANUAL DE USO DE PLATAFORMA PARA <audiencia>`.
- `# N. Título` área · `## N.M Título` funcionalidad · `Ruta: /ruta` opcional (entre el `##` y el primer `###`) ·
  `### K. Título` apartado (Lógica, Ubicación, Procedimiento, Resultado, Errores; se reconocen por el comienzo del título).
- **Negrita** `**texto**`: única marca en línea. Se conserva solo en el texto principal de los pasos.
- **Pasos:** lista numerada que arranca en 1 en cada apartado; viñetas debajo del paso, indentadas tres espacios.
- **Imagen de un paso:** `![alt](img/003.webp "zona: x y w h; x y w h")` en la línea siguiente al paso. En «Ubicación», en la línea
  siguiente al párrafo del paso. Zonas en % de la imagen: hasta 6, un decimal, `x+w` e `y+h` ≤ 100,5.

El texto de cada apartado se normaliza al mismo formato que el del PDF (`Etiqueta: texto`, `N. paso`,
`   - sub-ítem`) y pasa por el mismo parser: los chunks, los embeddings y las respuestas no cambian de forma.

## 4. Modelo de datos (migración `V258__help_manual_markdown_images.sql`)

| Tabla | Cambio |
|---|---|
| `help_manuals` | `+ source_format VARCHAR(12) NOT NULL DEFAULT 'PDF'` (`PDF`/`MARKDOWN`), `+ publish_report JSONB` (nula en PDF). `pdf_bytes` guarda el `manual.md` original en los Markdown |
| `help_manual_images` | nueva: `id`, `manual_id` (FK, cascade), `sha256`, `content_type`, `byte_size` (≤ 1 MB), `width`/`height` (≤ 2000), `image_bytes`. `UNIQUE (manual_id, sha256)`: la misma imagen se guarda una vez |
| `help_manual_step_details` | nueva: una fila por paso con imagen y/o negrita. `(manual_id, feature_number, block_type, step_index)` único; `rich_text`, `image_id`, `alt_text`, `highlight_zones` (JSONB) |

- `page_number` y `page_count` valen 0 en un manual Markdown (sin página).
- `help_manual_chunks`, sesiones y mensajes del chat y `help_feature_routes` no cambian.
- **Ciclo de vida:** las imágenes se guardan al registrar el manual (`INDEXING`). Al activar uno nuevo se borra el anterior de la
  audiencia y sus imágenes se van en cascada; un `FAILED` se borra con la siguiente subida. No hay limpieza aparte.
- **Orden de los pasos:** `HelpStepOrder` fija el ordinal de cada paso (procedimiento: pasos de corrido aunque haya subtítulos;
  ubicación: párrafos sin etiqueta). Lo usan el lector, el chat y `/help/features`, para que nadie cuente distinto.
- Las imágenes salen detrás de `HelpStepImagePort`: hoy es Postgres; mover a disco o bucket no toca la aplicación.

## 5. Reporte de publicación

Se arma al leer el paquete, viaja en la respuesta `202` y queda en `publish_report`. Una funcionalidad con problema grave no se
publica (`SKIPPED`); un problema de imagen publica el paso sin imagen (`WARNING`).

| `severity` | `code` | Cuándo |
|---|---|---|
| `SKIPPED` | `FEATURE_NUMBER_INVALID` | el título `##` no empieza con `N.M` |
| `SKIPPED` | `FEATURE_WITHOUT_BLOCKS` | ningún apartado reconocible con contenido |
| `SKIPPED` | `FEATURE_NUMBER_DUPLICATED` / `FEATURE_TITLE_DUPLICATED` | se publica la primera |
| `WARNING` | `IMAGE_MISSING`, `IMAGE_WITHOUT_ALT`, `IMAGE_INVALID_FORMAT`, `IMAGE_TOO_LARGE` | paso sin imagen |
| `WARNING` | `IMAGE_ZONE_INVALID` | imagen sin zonas |
| `WARNING` | `IMAGE_EXTRA`, `IMAGE_OUTSIDE_STEP`, `IMAGE_UNUSED`, `ROUTE_INVALID` | se usa la primera / se ignora / no se guarda / sin ruta |

Cada entrada trae `severity`, `code`, `message` en español y, si se conocen, `feature_number`, `feature_title` y `line`. El total de
publicadas, omitidas, imágenes y avisos va en el encabezado del reporte. Con el Markdown de prueba: 49 publicadas, 26 omitidas
(11 `FEATURE_WITHOUT_BLOCKS` + 15 `FEATURE_NUMBER_INVALID`), 9 imágenes, 0 avisos.

## 6. Endpoints (OpenAPI 4.80.0 → 4.81.0, solo aditivo)

Los campos nuevos van en snake_case y los opcionales se omiten cuando no hay dato.

| Endpoint | Cambio |
|---|---|
| `POST /api/llm/v1/help/manuals` | `file` acepta PDF o paquete ZIP. Los manuales Markdown responden `202` con `source_format: "MARKDOWN"` y `report` |
| `GET /api/llm/v1/help/manuals` | cada elemento suma `source_format` y, si es Markdown, `report` |
| `GET /api/llm/v1/help/manuals/{id}/file` | `application/pdf` o `text/markdown; charset=utf-8` (nombre con extensión `.md`) |
| `POST /api/llm/v1/help/chat` | suma `guide` (`feature_number`, `title`, `purpose`, `step_count`, `location`, `route`, `note`, `steps`, `suggestions`). Solo cuando la respuesta trae el paso a paso y la funcionalidad tiene al menos una imagen; nunca en un «seguir» |
| `GET /api/llm/v1/help/features/{n}` | cada ítem de paso suma `image` (`id`, `alt`, `width`, `height`, `zones`) y `rich_text` (solo si hay negrita). `page` puede ser 0 |
| `GET /api/llm/v1/help/step-images/{imageId}/content` | **nuevo**. `200` con `ETag: "<sha256>"`, `Cache-Control: private, max-age=86400`, `nosniff`; `304` con `If-None-Match`; `400` id no UUID; `401/403` sin sesión o sin permiso de Ayuda; `404` inexistente, de otra audiencia u organización o de un manual no activo |

`guide.steps` lleva primero los pasos `LOCATION` y después los `STEP`; `step_count` cuenta solo los `STEP`. Con el manual de prueba,
la funcionalidad 15.20 devuelve 9 pasos (2 de ubicación + 7 de procedimiento) y 9 imágenes.

**Autorización de la imagen:** la misma del chat (cuenta humana con algún permiso `llm.help-*.read`; audiencia resuelta por
`HelpAudienceResolver`). Devuelve 404 y no 403 para no revelar que existe.

## 7. Compatibilidad

- Con un manual PDF o una funcionalidad sin imágenes, las respuestas son las de antes (salvo `source_format: "PDF"` en el manual).
- Los constructores previos de `HelpItem`, `HelpChatResult` y de los DTO se conservan. `HelpManual` exige ahora `sourceFormat` y `report`.
- Se trazan `traceparent` y `X-Request-Id` como en el resto de la Ayuda; la Ayuda sigue sin LLM.

## 8. Pruebas

| Prueba | Qué cubre |
|---|---|
| `HelpManualMarkdownUploadIT` | subida, activación, reporte, reemplazo con borrado de imágenes, rechazos 400/413, archivo `text/markdown` |
| `HelpStepImageAuthorizationIT` | autorización, `ETag` y `304` de la imagen |
| **`HelpManualMarkdownEndToEndIT`** | de punta a punta: sube el paquete, espera `ACTIVE`, pregunta por la apariencia y recibe `guide` con 9 pasos con imagen (con `alt` y zonas; descarga cada imagen por su id con la ruta del endpoint y obtiene 200) y los 7 pasos completos en `reply` sin «seguir», `GET /help/features/15.20` trae las 9 imágenes con su `alt` y zonas (dos zonas en los pasos 4 y 5), la imagen responde 200 y luego 304 con su `ETag`; una funcionalidad sin imágenes (3.1) responde sin `guide` |

Para correr el último: `./mvnw -q -pl app -am test -Dtest=HelpManualMarkdownEndToEndIT -Dsurefire.failIfNoSpecifiedTests=false`.

## 9. Límites y fuera de alcance

- Límites: 25 MB por paquete, 1000 entradas, 1 MB y 2000×2000 por imagen, hasta 6 zonas por imagen, hasta 300 entradas de reporte.
- Solo el manual de alumno; docente, gestor y administrador siguen en PDF.
- No se corrige el contenido de las demás funcionalidades (3.8 a 3.10, área 1, «Roadmap»): solo se reportan.
- No se admiten subniveles `4.4.1` ni funcionalidades sin número.
- No se acepta un `.md` exportado directo de Docs con imágenes en base64.
- Imágenes en disco o bucket (queda detrás del puerto), tutor, agente del curso, RAG de cursos y AI Gateway: no se tocan.
- El conversor Docs → paquete, la vista previa y el visor de imágenes son del front.
- Encender el Centro de ayuda por manual en producción y desplegar: decisión aparte.
