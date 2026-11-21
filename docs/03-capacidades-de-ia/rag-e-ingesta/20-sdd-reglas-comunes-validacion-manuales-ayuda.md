# SDD — Reglas de validación comunes para manuales de ayuda PDF y Markdown

> **Estado:** IMPLEMENTADO en la rama `fix/reglas-comunes-validacion-manuales-ayuda`; contrato aprobado (§6,
> OpenAPI 4.115.0), pendiente de revisión del PR.
> **Fecha:** 2026-11-21 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`12-sdd-rag-manuales-ayuda.md`](12-sdd-rag-manuales-ayuda.md),
> [`14-sdd-robustez-parser-manuales-ayuda.md`](14-sdd-robustez-parser-manuales-ayuda.md) y
> [`17-sdd-manual-markdown-imagenes.md`](17-sdd-manual-markdown-imagenes.md).
> **Revierte en parte:** la decisión de 17 §3.1/§3.2 de aceptar «MANUAL DE USO DE PLATAFORMA PARA …» solo en Markdown
> («la regla del PDF no cambia», `HelpAudienceTitle`), y la de 12 §8.1 de leer la estructura del PDF en segundo
> plano (los embeddings siguen en segundo plano).
> **Base de datos:** sin migración. Se reutiliza `llm.help_manuals.publish_report` (JSONB, `V258`), hoy nulo en PDF.
> **Contrato:** sin cambios de esquema en OpenAPI. Cambian la semántica de `HelpManualResponse.report` y el momento
> en que `POST /help/manuals` rechaza un PDF mal estructurado (ver §6), lo que requiere aprobación según AGENTS.md §3
> «Consultar primero».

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
las mismas portadas aceptadas, los mismos rechazos con los mismos mensajes **en el mismo momento** (en el
pedido, antes de registrar), y la misma política para las funcionalidades problemáticas, con reporte en los
dos formatos. Vale igual para la primera carga y para cada actualización (una versión nueva por
`POST /help/manuals`).

**No es objetivo:**
- Validar que el contenido corresponda a la audiencia declarada (eso es otro SDD; hoy solo se valida la portada).
- Las reglas de imágenes y del paquete ZIP (nombres, entradas, tamaños de imagen): no existen en un PDF y
  quedan como están.
- Cambiar cómo el front muestra los errores (ver §8).

## 3. Reglas comunes

**Principio:** los dos formatos pasan por **el mismo camino de validación**. Solo cambia cómo se obtiene el
texto (PDFBox o el parser Markdown); a partir de ahí, portada, funcionalidades, omisiones, mensajes, momento
del rechazo y reporte son los mismos. Las reglas que solo existen en un formato (imágenes y entradas del ZIP;
páginas y texto extraíble del PDF) quedan como están.

### R1. Portada: mismo patrón y mismo lugar

`HelpAudienceTitle` deja de tener dos patrones. Queda uno solo, el que hoy usa el Markdown:

```
manual de (ayuda | uso de plataforma) para [los|las] (estudiantes|alumnos|docentes|profesores|gestores|administradores)
```

Se mantienen la normalización actual (sin mayúsculas ni tildes, `\s+` entre palabras, con lo que se toleran
saltos de línea) y la regla de que dos audiencias distintas en la portada no declaran ninguna. `declaredIn` y
`declaredInCover` se unifican en un único método.

**Qué es la portada (igual en los dos formatos):** todo el texto anterior a la primera línea que abre un área
(`N. Título`) o una funcionalidad (`N.M Título`).

- **Markdown:** las líneas anteriores al primer encabezado numerado de área (`# N. …`) o de funcionalidad
  (`## N.M …`). Un título escrito como encabezado (`# MANUAL DE USO DE PLATAFORMA PARA DOCENTES`) cuenta, porque
  no está numerado. Un logo o subtítulo antes del título deja de provocar un rechazo.
- **PDF:** el texto extraído de las páginas, en orden, hasta esa misma línea. Se usa el texto crudo, antes de
  quitar encabezados y pies repetidos (`HelpManualPageLines`), para no perder un título que se repita como
  encabezado de página. En la práctica es la portada o la página 1, como hoy. Si la página 1 es solo una
  imagen y el título está en la 2, ahora se acepta.

Solo cuentan las coincidencias con el patrón del título. Si el cuerpo menciona otra audiencia, no afecta,
porque queda después de la primera área o funcionalidad.

### R2. Mensajes de rechazo idénticos

Los dos caminos lanzan los mismos textos, definidos una sola vez en `HelpManualRules` (§4):

| Caso | Mensaje (400, `VALIDATION_ERROR`) |
|---|---|
| Sin título reconocible o con dos audiencias | «La portada tiene que declarar una sola audiencia: «MANUAL DE AYUDA PARA …» o «MANUAL DE USO DE PLATAFORMA PARA …» (estudiantes, docentes, gestores o administradores), antes de la primera línea numerada (ej. «1. Área» o «4.2 Título»)» |
| Audiencia distinta de la elegida | «La portada declara la audiencia X y elegiste Y» |
| Ninguna funcionalidad publicable (R4) | «El manual no tiene ninguna funcionalidad válida (N omitidas). Cada funcionalidad empieza con un título numerado (ej. 4.2 Título) y tiene al menos uno de los apartados: 1. Lógica del Sistema y Reglas de Negocio, 2. Ubicación en la Interfaz, 3. Procedimiento Paso a Paso, 4. Resultado Esperado y Estados del Sistema, 5. Errores Comunes, Límites y Reversibilidad.» |

### R3. Selección de funcionalidades: omitir y reportar, no fallar el manual

La decisión se toma **después de leer todo el manual**, sobre la lista completa de apariciones. Los dos lectores
ya tienen el documento entero en memoria. La aplica una sola clase compartida. Los códigos ya existen en el
enum del contrato.

| # | Situación | Resultado común |
|---|---|---|
| 1 | Aparición **sin apartados con contenido** cuyo número **sí** se publica en otra aparición | Se ignora sin reportar: es una mención (índice, referencia cruzada), no una funcionalidad perdida |
| 2 | Aparición sin apartados con contenido cuyo número **no** se publica en ninguna otra | `SKIPPED FEATURE_WITHOUT_BLOCKS` |
| 3 | Mismo número en dos o más apariciones con contenido | Se publica la que tiene **más apartados reconocidos**; si empatan, la primera del documento. Las demás: `SKIPPED FEATURE_NUMBER_DUPLICATED` |
| 4 | Mismo título (`HelpTitleKey`) entre las ganadoras de números distintos | Mismo criterio: `SKIPPED FEATURE_TITLE_DUPLICATED` |
| 5 | Ruta de pantalla inválida (`Ruta: …`) | `WARNING ROUTE_INVALID`; se publica sin ruta |

**Por qué «más apartados» y no «la primera».** Una funcionalidad real tiene sus cinco apartados. En cambio, una
entrada de índice que se cuela tiene, como mucho, el apartado 5 con texto arrastrado del cuerpo (14 §2). El filtro
`TOC_LINE` de `HelpManualPageLines` solo descarta líneas que son funcionalidad **y** terminan en relleno y número
de página. Una entrada con el título partido en dos líneas lo esquiva, que es lo que sugiere el mensaje del
`FAILED` de Docentes del 2026-11-12 (la 4.4 era la última entrada del índice). Si gana «la primera», se
publicaría la del índice y se omitiría la real. Con «más apartados», gana la real y la del índice queda en el
reporte. Para manuales sin ese problema, el resultado es el mismo que hoy en Markdown.

**Por qué la regla 1.** Evita que un índice no detectado llene el reporte con decenas de omisiones falsas, sin
esconder nada: si el número no se publica en ninguna parte, se reporta (regla 2).

**Ubicación en el reporte.** Markdown completa `line` como hoy. PDF deja `line` en `null` y pone la página en el
mensaje («… (página 12); se publicó la de la página 31»), conservando la pista de `duplicateMessage` sobre el
índice y los títulos partidos. No se agrega ningún campo al esquema.

**Única asimetría que queda, propia del formato:** `FEATURE_NUMBER_INVALID` solo existe en Markdown, donde un
`##` marca sin ambigüedad que la línea quería ser una funcionalidad. En PDF, una línea que no empieza con `N.M`
es texto común y no hay forma de saber que pretendía ser un título.

### R4. Rechazo en el pedido, en los dos formatos

Todo rechazo de contenido es un **`400` en el pedido**, antes de registrar el manual, tanto en PDF como en ZIP.
El PDF deja de quedar en `FAILED` por su contenido.

- El PDF se abre **una sola vez** en el pedido. Se extraen las páginas, se valida la portada (R1), se lee la
  estructura (R3) y se arma el reporte (R5). Hoy ya se abre el PDF completo en el pedido (`coverText` hace
  `Loader.loadPDF` de todo el documento solo para leer la página 1), así que lo que se agrega es la extracción de
  texto del resto de las páginas. `coverText` desaparece.
- **Costo medido** (PDFBox 3.0.5, JDK 21, heap de 256 MB, PDF sintético de texto con 50 líneas por página, el
  mismo `Loader` con caché en archivo temporal): 200 páginas → 0,4–0,8 s; 1.000 páginas (el tope
  `MAX_PAGES`) → 1,8 s. El corte del API Gateway es de 25 s. PDFBox no decodifica las imágenes para extraer
  texto, así que el peso del archivo (hasta 25 MB) no cambia mucho este costo. El E2E (§7) lo confirma con el
  PDF real.
- **Costo con PDFs reales** (medido en la revisión del PR, 2026-11-21; mismo `Loader` y `PDFTextStripper` por
  página, 3 núcleos y heap de 1 GB): dos documentos del repo con fuentes embebidas (`informes/*.pdf`),
  repetidos hasta llegar al tamaño. 200–225 páginas (≈ 1,7 MB) → 0,6–1,7 s; 1.000–1.035 páginas (≈ 8 MB) →
  2,9–4,5 s. Hasta el tope de páginas queda por debajo del criterio de 5 s de §7 y lejos de los 25 s del
  Gateway.
- El motivo original de 12 §8.1 para la carga asíncrona eran los embeddings (más de 1.000 bloques), no la
  lectura. Los embeddings **siguen en segundo plano**, igual que hoy en Markdown.
- Los errores propios del PDF que hoy terminan en `FAILED` (sin páginas, sin texto extraíble, más de 1.000
  páginas, ilegible) pasan también a `400` con su mensaje actual.
- `FAILED` queda solo para lo que ocurre en segundo plano, igual en los dos formatos: embeddings, conflicto
  al activar, cola rechazada y el reaper.

### R5. Reporte en los dos formatos, desde el `202`

El camino PDF arma un `HelpPublishReport` (funcionalidades publicadas, omitidas, `image_count = 0`, avisos y
entradas, con el mismo tope de 300 entradas) y lo guarda **al registrar el manual**, como ya hace el Markdown.
Así:

- `GET /help/manuals` devuelve `report` en los dos formatos desde que el manual está en `INDEXING`.
- Si después la indexación falla, el reporte se conserva (`HelpManualActivator.fail` solo toca estado y
  motivo) y `failure_reason` explica el fallo del segundo plano. No hace falta un reporte especial para
  `FAILED`.
- No hay que guardar el reporte al activar: `activate` no cambia.

## 4. Diseño técnico

| Componente | Cambio |
|---|---|
| `domain/help/HelpAudienceTitle` | Un solo patrón y un solo método público (`declaredIn`). Se elimina el comentario «la regla del PDF no cambia». |
| `application/service/help/HelpManualRules` (nueva) | Contiene los mensajes de R2, la portada de R1 (`coverOf(List<String> lines)`: corta en la primera línea de área o funcionalidad, con un solo patrón, `BODY_START`) y la selección de R3. Recibe apariciones neutras: `Occurrence(número, título, apartados, línea, página, origen)`, donde la línea (Markdown) o la página (PDF) solo se usan para el texto del reporte. Devuelve una decisión por aparición (`Verdict`): publicada, omitida con su entrada del reporte, o mención ignorada. Los avisos de ruta los agrega cada lector al publicar. No depende del formato. |
| `HelpMarkdownManualReader` | `Run.close` deja de decidir: acumula apariciones. Al terminar el recorrido llama a `HelpManualRules` y recién entonces publica las ganadoras (`publish` y `attach` de pasos). `coverAudience` usa `coverOf`. |
| `HelpManualParser` | Desaparecen `rejectDuplicates` y el filtro silencioso de funcionalidades vacías. Convierte los borradores del walker en apariciones, llama a `HelpManualRules` y devuelve `HelpParsedManual` (funcionalidades y reporte). |
| `HelpManualWalker.embeddedRoute` | Una ruta inválida agrega un aviso `ROUTE_INVALID` al borrador y la funcionalidad sigue sin ruta, en lugar de lanzar `HelpPdfExtractionException`. |
| `HelpPdfExtractor` / `HelpManualReader` | `extractPages` lanza `HelpPdfValidationException` (400) en todos sus errores. Se elimina `coverText`. Se agrega `read(byte[], HelpAudience)` → `HelpParsedManual`, simétrico al lector Markdown. |
| `HelpManualIngestionService.submit` (PDF) | Antes de registrar: tamaño y firma → 409 si hay otro en `INDEXING` → `reader.read` (portada, estructura, reporte; 400 si no pasa) → `register` con `pageCount` y `report` → encola **solo los embeddings**. `index` y `indexMarkdown` se unifican en un solo método. Desaparecen `requireMatchingAudience`, `parseOrFail`, `STRUCTURE_ERROR` y el `AtomicReference` del PDF pendiente. |
| `HelpManualActivator` / repositorio | Sin cambios: el reporte entra con `save` al registrar, como en Markdown. **No hay migración.** |

Arquitectura: la regla de portada sigue en `domain` (sin Spring). La selección de R3 es una regla de aplicación
compartida por los dos lectores (`application/service/help`). Al estar en una sola clase, los dos formatos no
pueden volver a divergir.

## 5. Compatibilidad

- **Más permisivo en lo que se acepta:** el título «uso de plataforma» en PDF, el título precedido por un logo o
  subtítulo en Markdown, y los duplicados o rutas inválidas en PDF, que hoy terminan en `FAILED`, pasan a
  aceptarse con reporte.
- **Rechazos más tempranos, no más rechazos:** lo que hoy un PDF descubre en segundo plano (`FAILED`) pasa a
  ser un `400` inmediato con el mismo motivo. No se registra la versión y el manual activo sigue igual, como ya
  pasa con el ZIP. El intento `FAILED` anterior del rol tampoco se borra, porque no se llega a registrar nada.
- **Caso límite que se vuelve más estricto:** un PDF cuya página 1 tenga una línea numerada (`1. Introducción`)
  *antes* del título. Hoy se acepta y con R1 se rechazaría. No se conoce ningún manual así; el mensaje de R2
  indica qué corregir: el título tiene que ir antes de la primera línea numerada.
- **Latencia:** el `POST` de un PDF suma la extracción de texto (≈ 1 s cada 200 páginas, §R4). Es una operación
  de admin poco frecuente.
- **Markdown:** cambian dos cosas menores. Una funcionalidad vacía cuyo número se publica en otra parte deja de
  reportarse (R3.1). Ante un número o un título repetido gana la aparición con más apartados en vez de la
  primera (R3.3), lo que solo cambia el resultado si la primera está incompleta. Quien arma los ZIP lo ve en el
  `report` del `202`: la entrada `SKIPPED` dice cuál aparición se publicó y por qué.
- **Manuales ya cargados:** no se reprocesan. Los `ACTIVE` siguen igual y el `FAILED` de Docentes se borra en la
  próxima subida aceptada de esa audiencia (`saveRegistered`).
- **Mensajes:** cambia el texto de tres rechazos. El front de manuales hoy no muestra el `detail` (§8), así que no
  rompe ninguna pantalla.

## 6. Contrato (requiere OK)

- **OpenAPI `llm-service.openapi.yaml`:** sin cambios de esquema. Se actualizan dos descripciones, versión menor
  4.114.0 → 4.115.0 (develop ya publicó la 4.113.0 y la 4.114.0):
  - `POST /help/manuals`: los dos formatos se validan completos en el pedido (portada, estructura, PDF legible).
    Un manual que no cumple responde `400` (ya documentado) y no se registra. `FAILED` queda solo para la
    indexación en segundo plano.
  - `HelpManualResponse.report`: también viene en manuales PDF, con `image_count = 0` y `line` vacío (la página va
    en `message`).
- **AsyncAPI:** sin cambios.
- **Comportamiento observable:** un PDF que hoy termina en `FAILED` por duplicados o por una ruta inválida pasa a
  `ACTIVE` con reporte. Uno que hoy termina en `FAILED` por falta de estructura o por ser ilegible pasa a `400`.

## 7. Pruebas

Unitarias:
- `HelpAudienceTitleTest` y `HelpAudienceTitleMarkdownTest`: los dos títulos en el método único; dos audiencias, ningún título, tildes, mayúsculas
  y saltos de línea; «MANUAL DE USO DE PLATAFORMA PARA DOCENTES» → `PROFESSOR`.
- `HelpManualRulesTest`:
  - portada que corta en la primera área o funcionalidad;
  - título como encabezado `#`;
  - logo o subtítulo antes del título;
  - otra audiencia mencionada después del corte, que no cuenta;
  - las cinco reglas de R3 con sus códigos, incluyendo el empate de apartados (gana la primera) y la aparición
    vacía de un número publicado (sin entrada);
  - tope de 300 entradas con los totales completos.
- `HelpManualParserTest`:
  - entrada de índice con el título partido que arrastra el apartado 5 → se publica la funcionalidad real y la
    del índice queda como `SKIPPED FEATURE_NUMBER_DUPLICATED` con las dos páginas;
  - el índice de 14 §2 sigue sin generar entradas.
- `HelpManualParserTest`: ruta inválida o insegura → `WARNING` con la página de la línea de la ruta, funcionalidad publicada sin ruta.
- **Paridad:** un mismo manual de prueba, en PDF y en `manual.md`, produce las mismas funcionalidades publicadas,
  las mismas entradas (código y número), el mismo rechazo con el mismo mensaje y el mismo código HTTP. Debe
  cubrir: portada válida, portada de otra audiencia, duplicado, vacío y ninguna funcionalidad.

Integración (Testcontainers, Postgres):
- PDF con portada «USO DE PLATAFORMA» → `202` con `report` → `ACTIVE`, con chunks y `publish_report` guardados.
- PDF con un número repetido → `202`, `report.skipped_features = 1` → `ACTIVE`.
- PDF con la portada de otra audiencia, sin ninguna funcionalidad o sin texto → `400` con el mensaje de R2 y sin
  filas nuevas.
- Fallo de embeddings en PDF → `FAILED` y `publish_report` conservado.

E2E en el entorno compartido: volver a subir sin cambios el PDF de Docentes del 2026-11-21. Verificar:
- que responde `202` y queda `ACTIVE`;
- que la 4.4 publicada es la del cuerpo y no la del índice (`GET /help/features/4.4`);
- el reporte;
- el tiempo del `POST`. Criterio: menos de 5 s, con amplio margen respecto de los 25 s del Gateway.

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
4. **`HelpPdfExtractionException`:** con R3 y R4 ningún camino de `help` la lanza, así que la clase y su
   manejador (`422 unprocessable_file`) se retiran en este mismo cambio.


## 9. Decisiones (preguntas abiertas resueltas, 2026-11-21)

Criterio común: **el mismo manual tiene el mismo resultado, con el mismo mensaje y en el mismo momento**, sea
PDF o ZIP, tanto al subir la primera versión como al actualizarla (actualizar es subir una versión nueva con
`POST /help/manuals`).

| # | Pregunta | Decisión | Dónde |
|---|---|---|---|
| P1 | ¿Dónde se busca el título? | En los dos formatos, en el texto anterior a la primera área o funcionalidad numerada, con el mismo patrón. | R1 |
| P2 | ¿`400` en Markdown y `FAILED` en PDF ante falta de estructura? | No. Los dos rechazan con `400` en el pedido. La extracción de texto del PDF pasa al pedido, porque se midió en ≈ 1 s cada 200 páginas y el PDF ya se abría entero para leer la portada. Solo los embeddings quedan en segundo plano. | R4 |
| P3 | ¿Política permisiva o endurecer el Markdown? | Permisiva en los dos, con reporte. Una sola clase decide para los dos formatos. | R3 |
| D1 | ¿Un índice no detectado llena el reporte con omisiones falsas? | No. Una aparición vacía de un número que se publica en otra parte se ignora; solo se reporta si el número no se publica en ninguna. | R3.1–R3.2 |
| D2 | ¿«Se publica la primera» puede publicar la entrada del índice? | Sí, era el riesgo del caso 4.4. Gana la aparición con más apartados; si empatan, la primera. El E2E verifica cuál 4.4 quedó publicada. | R3.3, §7 |
| D3 | ¿Qué reporte guarda un PDF en `FAILED`? | El mismo que se armó en el pedido. Los fallos de contenido ya no llegan a `FAILED` (son `400`), y para los del segundo plano el reporte se conserva y `failure_reason` explica el fallo. | R4, R5 |
| D4 | ¿Leer el título en toda la página 1 genera falsos «dos audiencias»? | No. La portada termina en la primera área o funcionalidad y solo cuentan las coincidencias con el patrón del título. | R1 |
| D5 | ¿Cómo se comparte la regla de omisión sin acoplarla al formato? | `HelpManualRules` recibe apariciones neutras (número, título, apartados, ubicación) y decide después de leer todo el manual. Cada lector publica las ganadoras. | §4 |

No quedan preguntas abiertas de diseño. El contrato (§6) se aprobó antes de implementar.
