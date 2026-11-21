# SDD — Reglas de validación comunes para manuales de ayuda PDF y Markdown

> **Estado:** PROPUESTO, pendiente de aprobación. **Fecha:** 2026-11-21 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`12-sdd-rag-manuales-ayuda.md`](12-sdd-rag-manuales-ayuda.md),
> [`14-sdd-robustez-parser-manuales-ayuda.md`](14-sdd-robustez-parser-manuales-ayuda.md) y
> [`17-sdd-manual-markdown-imagenes.md`](17-sdd-manual-markdown-imagenes.md).
> **Revierte en parte:** la decisión de 17 §3.1/§3.2 de aceptar «MANUAL DE USO DE PLATAFORMA PARA …» solo en Markdown
> («la regla del PDF no cambia», `HelpAudienceTitle`).
> **Base de datos:** sin migración. Se reutiliza `llm.help_manuals.publish_report` (JSONB, `V258`), hoy nulo en PDF.
> **Contrato:** sin cambios de esquema en OpenAPI. Cambia la semántica de `HelpManualResponse.report` (ver §6), lo que
> requiere aprobación según AGENTS.md §3 «Consultar primero».

## 1. Problema

El 2026-11-21, un admin de plataforma subió el PDF del manual de Docentes cinco veces y las cinco recibió
`400`:

```json
{ "status": 400, "code": "VALIDATION_ERROR",
  "detail": "La portada debe decir «MANUAL DE AYUDA PARA ESTUDIANTES / DOCENTES / GESTORES / ADMINISTRADORES»" }
```

La portada dice «MANUAL DE USO DE PLATAFORMA PARA DOCENTES». Ese título se acepta si el manual llega en ZIP
Markdown, pero no si llega en PDF. Los manuales reales de la plataforma usan ese título, así que el PDF queda
bloqueado sin un motivo de negocio. Los manuales activos de ADMIN y GESTOR (subidos el 2026-11-10) cargaron
antes de que existiera la validación de portada (2026-11-11); si se volvieran a subir hoy, también serían
rechazados.

Además del título hay otras diferencias. El mismo contenido se acepta o se rechaza según el formato en que
llega, y el rechazo ocurre en momentos distintos:

| Regla | PDF hoy | ZIP Markdown hoy |
|---|---|---|
| Título de portada | Solo `MANUAL DE AYUDA PARA …` (`HelpAudienceTitle.TITLE`) | `MANUAL DE AYUDA PARA …` o `MANUAL DE USO DE PLATAFORMA PARA …` (`COVER`) |
| Dónde se busca | Todo el texto de la página 1 | Primera línea no vacía de `manual.md` |
| Mensaje sin título | «La portada debe decir «MANUAL DE AYUDA PARA …»» | «La portada del manual tiene que declarar una sola audiencia: …» |
| Mensaje con otra audiencia | «El manual está dirigido a X pero se eligió la audiencia Y» | «La portada declara la audiencia X y elegiste Y» |
| Número de funcionalidad repetido | **Todo el manual en `FAILED`** (`HelpManualParser.rejectDuplicates`) | Se omite la repetida, se publica la primera y se agrega `SKIPPED FEATURE_NUMBER_DUPLICATED` al reporte |
| Título de funcionalidad repetido | **Todo el manual en `FAILED`** | `SKIPPED FEATURE_TITLE_DUPLICATED` |
| Funcionalidad sin apartados | Se descarta en silencio | `SKIPPED FEATURE_WITHOUT_BLOCKS` |
| Ruta de pantalla inválida (`Ruta: …`) | **Todo el manual en `FAILED`** (`HelpManualWalker.embeddedRoute`) | `WARNING ROUTE_INVALID`; se publica sin ruta |
| Ninguna funcionalidad publicable | `FAILED` en segundo plano (después del `202`) | `400` en el pedido |
| Reporte de publicación | No hay (`publish_report` nulo) | `HelpPublishReport` |

El caso que sufrió Docentes ilustra el costo: el intento del 2026-11-12 quedó en `FAILED` por «La funcionalidad
4.4 aparece más de una vez»; con un ZIP, ese mismo manual se habría publicado con un aviso.

## 2. Objetivo

Que un manual con el mismo contenido tenga **el mismo resultado** sin importar si llega en PDF o en ZIP:
las mismas portadas aceptadas, los mismos rechazos con los mismos mensajes, y la misma política para las
funcionalidades problemáticas, con reporte en los dos formatos.

**No es objetivo:**
- Validar que el contenido corresponda a la audiencia declarada (eso es otro SDD; hoy solo se valida la portada).
- Las reglas de imágenes y del paquete ZIP (nombres, entradas, tamaños de imagen): no existen en un PDF y
  quedan como están.
- Cambiar cómo el front muestra los errores (ver §8).

## 3. Reglas comunes propuestas

### R1. Portada: un solo patrón para los dos formatos

`HelpAudienceTitle` deja de tener dos patrones. Hay uno solo, el que hoy usa el Markdown:

```
manual de (ayuda | uso de plataforma) para [los|las] (estudiantes|alumnos|docentes|profesores|gestores|administradores)
```

Se mantienen la normalización actual (sin mayúsculas ni tildes, `\s+` entre palabras, con lo que se toleran
saltos de línea) y la regla de que dos audiencias distintas en la portada no declaran ninguna.

`declaredIn` y `declaredInCover` se unifican en un único método. **Qué se considera portada** sigue
dependiendo del formato, porque cada uno tiene la portada en un lugar distinto: en PDF es la página 1; en
Markdown, la primera línea no vacía. Ver la pregunta abierta P1.

### R2. Mensajes de rechazo idénticos

Los dos caminos lanzan los mismos textos, definidos una sola vez (por ejemplo en `HelpAudienceTitle` o en
una clase de mensajes del paquete `help`):

| Caso | Mensaje (400, `VALIDATION_ERROR`) |
|---|---|
| Sin título reconocible o con dos audiencias | «La portada tiene que declarar una sola audiencia: «MANUAL DE AYUDA PARA …» o «MANUAL DE USO DE PLATAFORMA PARA …» (estudiantes, docentes, gestores o administradores)» |
| Audiencia distinta de la elegida | «La portada declara la audiencia X y elegiste Y» |

### R3. Funcionalidades problemáticas: omitir y reportar, no fallar el manual

El PDF adopta la política que ya tiene el Markdown. Los códigos ya existen en el enum del contrato:

| Situación | Resultado común |
|---|---|
| Número repetido | Se publica la primera y se omite la siguiente: `SKIPPED FEATURE_NUMBER_DUPLICATED` |
| Título repetido | Igual: `SKIPPED FEATURE_TITLE_DUPLICATED` |
| Sin apartados con contenido | `SKIPPED FEATURE_WITHOUT_BLOCKS` |
| Ruta inválida | `WARNING ROUTE_INVALID`; se publica sin ruta |

El mensaje de cada entrada conserva la página del PDF (la información que hoy da `duplicateMessage`, incluida
la pista sobre las líneas del índice) para que el reporte sea útil.

Como el reporte nombra la funcionalidad omitida, no se pierde información: hoy el operador recibe un
`FAILED` sin nada publicado; con este cambio recibe un `ACTIVE` y la lista exacta de lo que quedó afuera.

### R4. Ninguna funcionalidad publicable

En los dos formatos el manual se rechaza con el mismo mensaje (`STRUCTURE_ERROR` de
`HelpManualIngestionService`, unificado con el texto del Markdown). Cambia **cuándo** se rechaza:

- **Markdown:** `400` en el pedido, como hoy.
- **PDF:** queda `FAILED` en segundo plano, como hoy, porque la extracción de 80 páginas con PDFBox se hace
  después del `202` a propósito, para no retener el pedido HTTP ni el PDF en memoria (ver 12 §8.1).

Ver la pregunta abierta P2.

### R5. Reporte en los dos formatos

El camino PDF construye un `HelpPublishReport` (funcionalidades publicadas, omitidas, `image_count = 0`,
avisos y entradas) y lo guarda en `help_manuals.publish_report` al activar o al fallar. Así,
`GET /help/manuals` devuelve `report` también en los manuales PDF.

## 4. Diseño técnico

| Componente | Cambio |
|---|---|
| `domain/help/HelpAudienceTitle` | Un solo patrón y un solo método público; se elimina el comentario «la regla del PDF no cambia». |
| `HelpManualIngestionService.requireMatchingAudience` | Usa el método unificado y los mensajes de R2. |
| `HelpMarkdownManualReader.read` | Usa los mismos mensajes de R2 (hoy tiene los suyos). |
| `HelpManualParser` | `rejectDuplicates` deja de lanzar excepciones: devuelve las funcionalidades publicables y las entradas del reporte. Las funcionalidades sin apartados pasan a reportarse en vez de filtrarse en silencio. |
| `HelpManualWalker.embeddedRoute` | Una ruta inválida pasa a ser un aviso: la funcionalidad queda sin ruta, en lugar de lanzar `HelpPdfExtractionException`. |
| Reglas de omisión | Se extrae a una clase compartida la decisión «publicar / omitir / avisar» que hoy vive en `HelpMarkdownManualReader.Run.close`, para que ambos lectores no la dupliquen y no vuelvan a divergir. |
| `HelpManualIngestionService.index` | Recibe el reporte del parser y lo persiste con el manual (`updateReport` o como parte de `activate`). |
| `HelpManualActivator` / repositorio | Guardar `publish_report` también para PDF. La columna existe: **no hay migración**. |

Arquitectura: la regla de portada vive en `domain` (sin Spring), como hoy. La política de omisión es una
regla de aplicación compartida por los dos lectores (`application/service/help`).

## 5. Compatibilidad

- **Más permisivo, no más estricto:** todo lo que hoy se acepta se sigue aceptando. Lo único que se vuelve
  aceptable es lo que hoy se rechaza (el título «uso de plataforma» en PDF) o lo que hoy termina en `FAILED`
  (duplicados y rutas inválidas en PDF).
- **Manuales ya cargados:** no se reprocesan. Los `ACTIVE` siguen igual y el `FAILED` de Docentes se borra
  solo en la próxima subida de esa audiencia (comportamiento actual de `saveRegistered`).
- **Mensajes:** cambia el texto de dos rechazos. El front de manuales hoy no muestra el `detail` (ver §8), así
  que no rompe ninguna pantalla. Ningún consumidor debería depender del texto exacto.

## 6. Contrato (requiere OK)

- **OpenAPI `llm-service.openapi.yaml`:** el esquema de `HelpManualResponse.report` ya existe y no cambia. Se
  actualiza la descripción para aclarar que también puede venir en manuales PDF (con `image_count = 0`).
  Versión menor: 4.112.0 → 4.113.0.
- **AsyncAPI:** sin cambios.
- **Comportamiento observable:** un PDF que hoy termina en `FAILED` por duplicados o por una ruta inválida
  pasa a terminar en `ACTIVE` con reporte.

## 7. Pruebas

Unitarias:
- `HelpAudienceTitleTest`: los dos títulos se aceptan en el método único; dos audiencias, ningún título,
  variantes con tildes, mayúsculas y saltos de línea; «MANUAL DE USO DE PLATAFORMA PARA DOCENTES» → `PROFESSOR`.
- `HelpManualParserTest`: número repetido → publica la primera y genera una entrada `SKIPPED` con páginas;
  título repetido; funcionalidad sin apartados reportada; el caso del índice de 14 §2 sigue sin generar
  duplicados.
- `HelpManualWalkerTest`: ruta inválida → `WARNING`, funcionalidad publicada sin ruta.
- Paridad: un mismo manual de prueba, en versión PDF y en versión `manual.md`, produce las mismas
  funcionalidades publicadas, las mismas entradas omitidas (mismo código y número) y los mismos rechazos con
  el mismo mensaje.

Integración (Testcontainers, Postgres):
- PDF con portada «USO DE PLATAFORMA» → `202` → `ACTIVE`, con chunks y `publish_report` guardados.
- PDF con un número repetido → `ACTIVE` y `report.skipped_features = 1`.
- PDF con la portada de otra audiencia → `400` con el mensaje de R2 y sin filas nuevas.
- PDF sin ninguna funcionalidad → `FAILED` con el mensaje unificado.

E2E en el entorno compartido: volver a subir el PDF de Docentes del 2026-11-21 sin modificarlo y verificar
`ACTIVE`, más el reporte si queda alguna 4.4 repetida.

Gate: `git diff --check`, `./mvnw clean compile`, `./mvnw verify` (Checkstyle, PMD, cobertura ≥ 90 %) y
`./mvnw jacoco:report`.

## 8. Fuera de alcance (detectado, para reportar)

1. **Front (`2026-PIV-TPI-FE`, `help-manuals-page.component.ts`, `mapError`):** ante cualquier `400`, muestra
   «El servidor no aceptó el paquete. Revisá que el ZIP sea la exportación «Página web (.zip)» de Google
   Docs…», aunque se haya subido un PDF, y nunca muestra el `detail`. Fue lo que impidió diagnosticar el
   incidente desde la pantalla. Además, el front tendría que mostrar el `report` de los manuales PDF que
   introduce R5.
2. **Observabilidad del backend:** los `400` de la subida no dejan el motivo en el log
   (`RequestCorrelationFilter` solo registra `POST … -> 400`). Convendría un `WARN` con el código de
   validación y el `request_id`, sin contenido del manual.
3. **Validación del contenido contra la audiencia:** la portada puede coincidir con la audiencia elegida
   aunque el contenido sea de otro rol. Se analizó por separado (rutas por audiencia y similitud de
   embeddings).

## 9. Preguntas abiertas

- **P1. Dónde se busca el título.** ¿Igualamos también el lugar? Una opción es que en Markdown se acepte el
  título en cualquier línea anterior al primer `#` (lo que equivale a la «página 1»). Así un manual Markdown con
  logo o subtítulo antes del título no se rechazaría. Propuesta: sí, porque es más permisivo y no rompe nada.
- **P2. Momento del rechazo estructural en PDF.** ¿Se acepta que «ninguna funcionalidad publicable» sea un
  `400` en Markdown y un `FAILED` en PDF? Moverlo al pedido en PDF obliga a extraer el texto de todo el PDF de
  forma síncrona (latencia y memoria con 25 MB). Propuesta: mantenerlo como está y documentarlo.
- **P3. Duplicados en PDF.** ¿Se prefiere la política permisiva (R3) o, al revés, endurecer el Markdown para
  que falle como el PDF? Este SDD propone la permisiva porque viene con reporte y no deja la audiencia sin
  manual por un error menor.
