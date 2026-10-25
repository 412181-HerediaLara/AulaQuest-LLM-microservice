# Spike 06 — RAG sobre material teórico alojado en repositorios de GitHub

> **Tipo de documento:** Spike de investigación técnica y diseño de integración.
> **Área:** Ingesta y recuperación de material (EP-09).
> **Pregunta:** ¿cómo convertir un enlace a un repositorio de GitHub en material RAG consultable,
> con citas verificables (`repo · ruta · sección · commit`), reutilizando el pipeline vigente y sin
> romper sus contratos?
> **Fecha de vigencia:** Octubre 2026.
> **Regla de evidencia:** toda cifra lleva **fuente y fecha**, o queda marcada **`(a medir)`** con su
> plan de medición. Las referencias al código apuntan al estado de la rama
> `feature/ep09-rag-repositorio-github`.
> **Relación con otros documentos:** se apoya en
> [01 — Almacenamiento e ingesta](01-almacenamiento-e-ingesta.md),
> [03 — Operación y contrato de ingesta](03-operacion-y-contrato-de-ingesta.md),
> [04 — RAG comparado](04-spike-automatizacion-de-rag.md) y
> [05 — Spec de ampliación del contrato de material](05-spec-ampliacion-contrato-material.md).
> La ficha de backlog es
> [`LLM-EP09-SPIKE-02`](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/spike-02-rag-repositorio-github.md).

---

## Tabla de contenido

1. [Objetivo, método y criterios](#1-objetivo-método-y-criterios)
2. [El pipeline vigente y por qué `LINK` no alcanza](#2-el-pipeline-vigente-y-por-qué-link-no-alcanza)
3. [Alternativas de obtención del repositorio](#3-alternativas-de-obtención-del-repositorio)
4. [Selección de contenido y extracción](#4-selección-de-contenido-y-extracción)
5. [Chunking, metadata y citas](#5-chunking-metadata-y-citas)
6. [Versión, idempotencia y reingesta](#6-versión-idempotencia-y-reingesta)
7. [Integración con el contrato vigente](#7-integración-con-el-contrato-vigente)
8. [Seguridad y límites](#8-seguridad-y-límites)
9. [Costo y performance](#9-costo-y-performance)
10. [Arquitectura propuesta](#10-arquitectura-propuesta)
11. [Plan de medición](#11-plan-de-medición)
12. [Decisiones abiertas y bloqueantes](#12-decisiones-abiertas-y-bloqueantes)
13. [Historias derivadas propuestas](#13-historias-derivadas-propuestas)
14. [Riesgos y supuestos](#14-riesgos-y-supuestos)
15. [Material desde Cursos: Markdown editable y repositorios](#15-material-desde-cursos-markdown-editable-y-repositorios)
    - 15.1. Payload propuesto del evento
    - 15.2. Indexado y vectorizado: alternativas y optimización
    - 15.3. Subcarpetas, unidades y consultas
    - 15.4. Reglas de nomenclatura del repositorio
    - 15.5. Editor Markdown: alta, edición y baja
16. [Referencias](#16-referencias)

---

## 1. Objetivo, método y criterios

### 1.1. Objetivo

Determinar **cómo** ingerir material teórico que hoy vive en repositorios de GitHub —apuntes en
Markdown, guías en PDF, imágenes y documentos de oficina— y dejarlo consultable por el tutor con
citas que permitan abrir el archivo y la sección exactos. El resultado esperado es una decisión de
diseño con evidencia, no una implementación.

### 1.2. Método

1. Relevar el pipeline actual y sus puntos de extensión (hecho; §2).
2. Enumerar las alternativas de obtención y compararlas con los mismos criterios (§3).
3. Definir qué se indexa y qué se excluye (§4) y cómo se fragmenta y cita (§5).
4. Resolver versión e idempotencia (§6) e integración con contratos (§7).
5. Analizar seguridad (§8), costo (§9) y proponer la arquitectura mínima (§10).
6. Medir con repositorios reales según §11; toda cifra pendiente queda `(a medir)`.

### 1.3. Criterios de evaluación

| Criterio | Qué se mide |
|---|---|
| **Fidelidad** | ¿Se recupera el texto completo y en orden, con encabezados y tablas preservados? |
| **Calidad de cita** | ¿La cita identifica repo, archivo, sección y revisión sin ambigüedad? |
| **Costo** | Requests a GitHub, bytes transferidos, tokens de embedding, almacenamiento |
| **Latencia** | Tiempo de obtención + extracción + chunking + embeddings por repo |
| **Complejidad operativa** | Dependencias nuevas, credenciales, workers, reintentos, cuotas |
| **Seguridad** | Superficie SSRF, manejo de tokens, contenido malicioso, límites |
| **Versionado** | Reproducibilidad por commit, reingesta incremental, idempotencia |
| **Modo SIN IA** | ¿El material queda recuperable por FTS sin embeddings? |
| **Licencia/permiso** | ¿Se puede indexar y citar el contenido? ¿Queda registrado? |

---

## 2. El pipeline vigente y por qué `LINK` no alcanza

### 2.1. Lo que ya existe

| Pieza | Estado actual | ¿Se reutiliza? |
|---|---|---|
| Orígenes | `SourceType`: `FILE`, `LINK`, `VIDEO` | Se necesita un origen nuevo |
| Entrada HTTP | `POST /api/llm/rag/documents` (multipart) y `/sample` | No sirve para un repo |
| Entrada asíncrona | `COURSE_MATERIAL_PUBLISHED` en `courses.events` | Sí, con un `source_type` nuevo |
| Cola | `rag_ingestion_jobs` + `FOR UPDATE SKIP LOCKED` | Sí, sin cambios |
| Worker | `RagIngestionJobWorker` con `switch` exhaustivo por `SourceType` | Se agrega un caso |
| Extracción | `DocumentExtractionPort` (Tika/PDFBox), `UrlExtractionPort` (Jsoup) | Sí para binarios; falta Markdown |
| Chunking | `TextChunker` (1000/200/100 por defecto) + `ChunkSanitizer` | Sí, con preproceso Markdown |
| Calidad | `RagQualityService` / `IngestionQualityEvaluator` | Sí, con umbrales a revisar |
| Embeddings | `EmbeddingPort` (768 dimensiones), lotes de 16 | Sí, sin cambios |
| Índice | `rag_chunks.embedding vector(768)` + HNSW + `content_tsv` (FTS español) | Sí |
| Idempotencia | `content_id` + `version`, `content_hash` SHA-256, outbox | Sí, con la revisión como parte de la identidad |
| Aislamiento | `course_cohort_id` en documentos; JOIN en retrieval | Sí |

**Conclusión parcial:** el indexado, el chunking, los embeddings, pgvector y la cola **no necesitan
cambios** si el nuevo adaptador entrega páginas de texto (`ExtractedPage`). Lo que falta es el
**contrato de origen**, la **metadata de archivo/revisión** y la **extracción específica**.

### 2.2. Por qué `LINK` no es la solución

`LINK` está definido como una **página web externa**, extraída con Jsoup a **profundidad 0**
(`UrlExtractionPort`), y el worker crea **una sola** `ExtractedPage` con el texto principal
(`HtmlExtractionAdapter`). Un repositorio:

- tiene **muchos archivos** y una estructura de directorios;
- tiene **revisiones** (rama, tag, commit) y no una URL estable de contenido;
- mezcla Markdown, PDFs, imágenes y código;
- necesita **citas por archivo y sección**, no una cita única "página 1";
- puede requerir **autenticación** para repos privados.

Forzarlo dentro de `LINK` haría que el alumno reciba "según el link" sin poder ubicar el archivo, y
rompería el reintento y el reporte de resultados, que asumen una página.

> **Decisión de encuadre:** el repositorio es un **origen de material** distinto, no un `LINK`.

---

## 3. Alternativas de obtención del repositorio

### 3.1. Opciones

| # | Mecanismo | Cómo funciona | Ventajas | Costos/riesgos |
|---|---|---|---|---|
| **A** | **API de contenidos** (`GET /repos/{owner}/{repo}/contents/{path}?ref={sha}`) | Lista el árbol y devuelve cada archivo en base64 | Selectivo, simple, permite subdirectorio; sin clonar | N+1 requests; rate limit; base64 infla ~33 % |
| **B** | **`raw.githubusercontent.com`** | Descarga directa por archivo y ref | Muy simple, sin token para públicos | No lista el árbol; no sirve para descubrir archivos; rate limit propio |
| **C** | **Tarball/zipball** (`codeload.github.com`) | Una descarga del repo en una revisión, se descomprime en streaming | 1 request; rápido en repos medianos; reproducible por commit | Descarga todo; riesgo de zip bomb; hay que filtrar después |
| **D** | **Clon superficial** (`git clone --depth 1 --filter=blob:none`) | Clona y recorre el working tree | Máxima flexibilidad; incremental con `git fetch` | Requiere binario `git` o JGit; más superficie operativa; no apto para contenedor mínimo |
| **E** | **GraphQL de GitHub** | Consulta árbol + blobs en una sola query | Eficiente en requests; tipado | Complejidad de query; límites de nodos; token obligatorio |

### 3.2. Comparación preliminar

| Criterio | A · Contents | B · Raw | C · Tarball | D · Clon | E · GraphQL |
|---|---|---|---|---|---|
| Descubre el árbol | ✅ | ❌ | ✅ | ✅ | ✅ |
| Subdirectorio | ✅ | ✅ (por archivo) | ⚠️ filtrar | ✅ | ✅ |
| Requests por repo | N archivos | N archivos | 1 | 1 (+ fetch) | 1–pocas |
| Repo grande | ❌ rate limit | ❌ | ✅ | ✅ | ⚠️ nodos |
| Repo privado | ✅ token | ✅ token | ✅ token | ✅ SSH/token | ✅ token |
| Dependencia nueva | Cliente HTTP | Cliente HTTP | Cliente HTTP + tar | JGit/git | Cliente GraphQL |
| Complejidad | Baja | Muy baja | Media | Alta | Media |
| Recomendado para | MVP y subdirectorios | Casos puntuales | Repos medianos/grandes | Fase 2 | Optimización |

### 3.3. Recomendación preliminar

1. **MVP:** **API de contenidos (A)** con un límite duro de archivos (por ejemplo, 200) y de tamaño
   total (por ejemplo, 10 MB de texto). Es la opción con menos piezas y la que mejor permite indexar
   **solo un subdirectorio** (`/tree/main/docs`).
2. **Fallback automático a tarball (C)** cuando el árbol supere el límite de archivos o el repo sea
   grande. El tarball se procesa en streaming con límites de tamaño y cantidad de entradas.
3. **Raw (B)** queda como optimización para archivos individuales ya descubiertos, no como mecanismo
   principal.
4. **Clon (D)** y **GraphQL (E)** se descartan para el MVP: agregan dependencias o complejidad sin
   resolver el caso de uso.

> La comparación definitiva se completa con las mediciones de §11 (requests, tiempo y bytes por
> repositorio de muestra). Toda cifra de rate limit debe **verificarse contra la documentación
> vigente de GitHub** al momento de implementar.

### 3.4. Resolución de la URL

El enlace que carga el docente puede tener varias formas. El adaptador debe **canonicalizar** y
rechazar lo que no sea GitHub:

| Entrada | Interpretación |
|---|---|
| `https://github.com/owner/repo` | repo completo, rama por defecto |
| `https://github.com/owner/repo/tree/<ref>` | repo en una rama/tag/commit |
| `https://github.com/owner/repo/tree/<ref>/<path>` | subdirectorio |
| `https://github.com/owner/repo/blob/<ref>/<path>` | archivo individual |
| `https://raw.githubusercontent.com/...` | archivo individual (se normaliza) |
| Cualquier otro host | **rechazo** (`SOURCE_REJECTED`) |

Reglas:

- Normalizar `owner/repo` a minúsculas solo donde GitHub lo permite (owner y repo no distinguen
  mayúsculas; las rutas **sí**).
- Resolver la `ref` a un **commit SHA** antes de indexar. Si no se especifica, usar la rama por
  defecto y fijar el SHA resultante.
- Rechazar `..`, rutas absolutas y symlinks que salgan del repo.
- No seguir submódulos ni LFS en el MVP (detectar el puntero `version https://git-lfs.github.com/spec/v1`).

---

## 4. Selección de contenido y extracción

### 4.1. Qué se indexa

| Tipo | Extensión/MIME | Tratamiento | Fase |
|---|---|---|---|
| Markdown | `.md`, `.markdown` | Parser Markdown → texto con estructura de encabezados | MVP |
| Texto plano | `.txt`, `text/plain` | `TextChunker` directo | MVP |
| PDF | `.pdf` | `DocumentExtractionPort` (Tika/PDFBox) + OCR si aplica | MVP |
| Oficina | `.docx`, `.pptx`, `.xlsx` | `DocumentExtractionPort` | MVP |
| CSV | `.csv` | Extracción de texto; tablas como `PageType.TABLE` | Fase 2 |
| Imágenes sueltas | `.png`, `.jpg`, `.webp` | OCR y/o visión | Fase 2 |
| Código fuente | `.java`, `.ts`, `.py`, … | Indexación como texto **solo si el material es técnico** | A decidir |
| HTML | `.html` | Jsoup local (sin red) | Fase 2 |

**Exclusiones por defecto:** `.git/**`, `node_modules/**`, `vendor/**`, `dist/**`, `build/**`,
`target/**`, archivos `*.min.*`, binarios, videos, `.zip`/`.tar`, archivos > límite y todo lo que no
esté en la allowlist. Cada exclusión se registra con su motivo para poder explicar por qué un
documento no aparece.

### 4.2. Markdown: el caso principal

Un README o un apunte en Markdown no es "texto plano con símbolos": sus encabezados definen la
estructura de citas. El preproceso mínimo:

1. Parsear encabezados (`#`, `##`, `###`) y conservar la **jerarquía** (`H1 > H2 > H3`).
2. Quitar bloques que no aportan al contenido recuperable: badges, HTML de navegación, índices
   automáticos, comentarios.
3. Conservar **bloques de código** y tablas: en material técnico suelen ser la respuesta.
4. Convertir cada sección (o grupo de párrafos bajo un encabezado) en una unidad con
   `sectionTitle = "H1 > H2"`.
5. Resolver imágenes: en el MVP se **omiten** (no se descargan); se registra su existencia. En fase 2
   se pueden bajar y pasar por OCR/visión, reutilizando `RagVisualIndexer`.

> **Riesgo:** el `TextChunker` actual deriva `sectionTitle` de la primera línea "con pinta de
> encabezado" (heurística). Para Markdown conviene **inyectar la sección real** antes de chunkear,
> no confiar en la heurística.

### 4.3. Fronteras con el pipeline actual

- La extracción debe devolver `List<ExtractedPage>`; el indexador ya acepta texto sin binario
  (`RagMaterialIndexer.ingestText`).
- Los binarios dentro del repo se delegan en `DocumentExtractionPort` con las **mismas**
  validaciones de firma y tamaño que `FILE`.
- `rag_pages` tiene `UNIQUE(document_id, page_number)`: si se mapea **un archivo = una página**, el
  `page_number` es el ordinal del archivo. Esto es simple pero pierde la ruta; ver §5.
- El umbral de calidad (`minCharsPerPage = 100`) y la proporción de páginas sin chunks pueden
  comportarse distinto en repos con muchos archivos cortos. Hay que **medir** y, si hace falta,
  evaluar la calidad por archivo agregado, no por página.

---

## 5. Chunking, metadata y citas

### 5.1. El problema de la cita

Hoy un chunk cita `documento · página · sección`. En un repo, `página` no significa nada y la
sección puede repetirse en diez archivos. La cita debe ser:

```
owner/repo @ <commit-sha> · docs/arquitectura/decisiones.md · "3. Decisiones > 3.2. RAG"
```

Sin **ruta** y **revisión** por chunk, dos archivos con el mismo encabezado son indistinguibles y la
cita deja de ser verificable.

### 5.2. Opciones de metadata

| Opción | Cambio | Ventajas | Desventajas |
|---|---|---|---|
| **M1 · Codificar en `section_title`** | Ninguno | Cero migración | Hack; límite 255; rompe filtros y presentación; difícil de parsear |
| **M2 · Reusar `document_name`** | Ninguno | Visible en la UI actual | Un documento por archivo implicaría N `rag_documents`, contra el modelo de material |
| **M3 · Agregar `source_path` + `source_revision` a `rag_chunks`** | Migración DDL | Cita exacta, filtros, reingesta por archivo | Requiere aprobación explícita; toca esquema y consultas |
| **M4 · Agregar `metadata JSONB` a `rag_chunks`** | Migración DDL | Flexible para futuros orígenes | Consultas menos tipadas; validación en aplicación |

**Recomendación:** **M3** para el MVP (dos columnas explícitas y un índice por `document_id,
source_path`), porque el caso de uso es estable y la cita es un requisito funcional, no un extra.
`metadata JSONB` se reserva para cuando aparezcan más orígenes con metadata heterogénea.

> **Bloqueante:** M3/M4 son DDL. Según `AGENTS.md` §3, **no se crea ninguna migración sin
> instrucción explícita del usuario**. El spike solo propone la migración y su justificación.

### 5.3. Estrategia de chunking

1. **Unidad de extracción:** un archivo → una o más `ExtractedPage` (una por sección de nivel 2, por
   ejemplo).
2. **Chunking:** `TextChunker` con los parámetros vigentes (1000/200/100) como línea base.
3. **Encabezado de cita:** anteponer al texto del chunk un prefijo estable
   `[Fuente: owner/repo · ruta · sección]`, como ya hace `RagVisualIndexer` para tablas/OCR.
4. **Metadatos:** `source_path`, `source_revision`, `section_title`, `page_type` (TEXT o TABLE).
5. **Código:** si se indexa, no partir un bloque de código por la mitad; tratar el bloque como unidad
   y marcarlo (a decidir si `page_type = TEXT` o un valor nuevo, que sería cambio de enum).

**A medir:** recall@K con chunking por sección vs. chunking plano; y si el prefijo de cita mejora o
contamina la similitud.

### 5.4. Mapeo al modelo actual

| Concepto del repo | Campo actual | Comentario |
|---|---|---|
| `owner/repo` | `RagDocument.fileName` / `document_name` | Nombre legible del material |
| URL canónica | `source_url` | Ya existe en la tabla, no se expone en la API |
| Commit SHA | `source_revision` (nuevo) o `object_ref` | `object_ref` está pensado para bucket/key; no abusar |
| Ruta del archivo | `source_path` (nuevo) | Necesario para citar |
| Sección | `section_title` | Ya existe |
| Hash del contenido | `content_hash` | SHA-256 del texto consolidado, no del commit |
| Archivo ordinal | `page_number` | Solo si se mapea archivo→página |

---

## 6. Versión, idempotencia y reingesta

### 6.1. Identidad

- La identidad del material sigue siendo **`course_cohort_id` + `content_id` + `version`**.
- La **revisión indexada** es el **commit SHA** resuelto, no la rama. Se guarda con el documento y
  con cada chunk.
- `content_hash` sigue siendo el SHA-256 del contenido textual consolidado; sirve para deduplicar
  material idéntico entre orígenes.

### 6.2. Reglas

| Caso | Comportamiento esperado |
|---|---|
| Mismo `content_id` + misma `version` + mismo commit | No reprocesa; responde idempotente |
| Mismo `content_id` + `version` nueva + commit nuevo | Indexa la revisión nueva, activa y retira la anterior con auditoría |
| Rama móvil sin commit explícito | Resuelve el SHA al momento de encolar y lo congela en el job |
| Commit ya indexado con otro `content_id` | Deduplica por `content_hash` y enlaza el material al documento existente |
| Reingesta parcial | Fase 2: diff por `blob sha` para no reembeber archivos sin cambios |

### 6.3. Reingesta incremental (fase 2)

El árbol de Git trae el `sha` de cada blob. Comparando el árbol nuevo con el indexado se puede
reindexar **solo lo que cambió**. Requiere guardar el `blob sha` por archivo (parte de
`source_revision` o una tabla de archivos). Para el MVP, reindexar el repo completo es aceptable si
el tamaño está acotado.

### 6.4. Qué NO hacer

- No usar la rama (`main`) como identidad de versión: cambia sin que cambie el `version` del material.
- No reutilizar `content_hash` para guardar el commit: son cosas distintas y se necesitan ambas.
- No borrar físicamente la versión anterior: el retiro es lógico y auditado, como hoy.

---

## 7. Integración con el contrato vigente

### 7.1. Opciones

| # | Opción | Cambios | Veredicto |
|---|---|---|---|
| **I1** | **`source_type = REPOSITORY`** publicado por Tema 02 en `COURSE_MATERIAL_PUBLISHED` | Enum + CHECK en dos tablas + AsyncAPI + OpenAPI + listener + worker + config | **Recomendada**: respeta la propiedad del material y el flujo vigente |
| **I2** | **Endpoint propio** `POST /api/llm/rag/documents/repository` | Nuevo DTO, endpoint, autorización, OpenAPI | Útil para pruebas; duplica la puerta de entrada y la UI |
| **I3** | **Reutilizar `LINK`** detectando GitHub por host | Ninguno | **Descartada**: semánticamente falsa, rompe reintentos y citas |

### 7.2. Piezas a tocar con I1 (solo diseño en este spike)

1. `SourceType`: nuevo valor `REPOSITORY` (o `GITHUB`; decidir nombre).
2. Migración Flyway: ampliar los `CHECK` de `rag_documents.source_type` y
   `rag_ingestion_jobs.source_type`.
3. `CourseMaterialListener.resolveSourceType` / `externalEnabled`: admitir el valor y validar host.
4. `RagIngestionJobWorker.extract`: nuevo caso del `switch` exhaustivo.
5. Nuevo puerto `RepositoryExtractionPort` + adaptador `GitHubRepositoryExtractionAdapter`.
6. `RagSourceProperties`: flag `repository-enabled` (o `github-enabled`) configurable.
7. `RagIngestionJobRepository.observeMaterialResults`: incluir el nuevo tipo en el filtro.
8. `RagJobFailureClassifier`: mapear 404/401/403/429/timeout a códigos existentes o nuevos.
9. Contratos: AsyncAPI bilateral, AsyncAPI principal y OpenAPI (enum y campos opcionales).
10. Tests: listener, contrato, worker, repositorio y flujo IT con WireMock.

### 7.3. Campos del contrato

Para no inventar campos, el **MVP puede codificar `ref` y `path` en la URL**:

```
https://github.com/owner/repo/tree/<ref>/<path>
```

Ventajas: no agrega campos al evento ni a la tabla. Desventajas: la URL es frágil y hay que
parsearla con validación estricta.

Si se prefiere un contrato explícito (recomendado a mediano plazo), se agregan campos opcionales
`source_ref` y `source_path` al material. Eso **es cambio de contrato** y requiere acuerdo con
Tema 02.

### 7.4. Flag y despliegue

- El origen debe poder **deshabilitarse por configuración** (`llm.rag.sources.repository-enabled=false`
  por defecto en producción hasta que haya aprobación).
- Sin el flag, un evento con `source_type=REPOSITORY` se rechaza de forma explícita (no se ignora en
  silencio).

---

## 8. Seguridad y límites

### 8.1. Superficie SSRF

- Toda salida pasa por `OutboundUrlGuard`: esquema `https`, resolución a IP pública, máximo 5
  redirecciones revalidadas.
- Allowlist explícita de hosts de GitHub: `github.com`, `api.github.com`,
  `raw.githubusercontent.com`, `codeload.github.com`.
- Rechazar `http`, `git://`, `ssh://`, `file://` y cualquier host fuera de la allowlist.
- Los redirects de GitHub hacia `objects.githubusercontent.com` deben incluirse en la allowlist o
  manejarse con la validación de IP pública; **verificar en la implementación**.

### 8.2. Tokens

- Repos públicos: token opcional, pero recomendable para elevar el rate limit.
- Repos privados: **fine-grained PAT** de solo lectura de contenidos, alcance por repositorio,
  rotable y guardado en el gestor de secretos del entorno.
- El token **nunca** se persiste en `rag_ingestion_jobs`, `event_dead_letter`, logs ni eventos; se
  resuelve en el adaptador y se redacta en errores.
- No se aceptan tokens provistos por el usuario en la URL.

### 8.3. Contenido

- Límites duros: tamaño por archivo, total descomprimido, cantidad de archivos, profundidad de
  directorios y tiempo máximo de extracción.
- Protección de zip bomb al descomprimir tarballs (ratio máximo, entradas máximas).
- Sin ejecución de contenido; Markdown se trata como datos.
- Detección de instrucciones embebidas: el pipeline ya marca `instruction_suspect`.
- Detección de licencia vía API (`license`) y registro; sin licencia clara, **no se indexa** hasta
  que el docente autorice.
- Repos de alumnos o con datos personales quedan **fuera del alcance**.

---

## 9. Costo y performance

### 9.1. Modelo de costo

| Componente | Driver | Estimación |
|---|---|---|
| Requests a GitHub | Archivos o tarball | 1 + N (contents) o 1 (tarball) `(a medir)` |
| Transferencia | Tamaño del repo comprimido | `(a medir)` por repo de muestra |
| Embeddings | Tokens de texto indexado | 768 dimensiones; precio del proveedor vigente `(a medir)` |
| Almacenamiento | Chunks × 768 floats + texto | ~3 KB por chunk de 1000 caracteres `(a medir)` |
| Reingesta | Frecuencia de commits | Completa (MVP) vs. incremental (fase 2) |

### 9.2. Órdenes de magnitud a verificar

- Un repo de apuntes de 50 archivos Markdown, ~500 KB de texto, produce del orden de **500–800
  chunks** y **una sola tanda de embeddings** con lotes de 16 `(a medir)`.
- Un repo de 500 archivos supera el límite del MVP y debe ir por tarball o rechazarse con motivo.
- El costo de embeddings de un repo de ese tamaño debería ser bajo frente al costo de una sola
  consulta de generación; **medirlo, no asumirlo**.

### 9.3. Latencia

- Objetivo: ingesta asíncrona, no bloquea la carga del docente.
- Medir P50/P95 de: resolución de URL, descarga, extracción, chunking, embeddings y persistencia.
- El cuello de botella esperado son los embeddings (lotes de 16) y la cantidad de archivos, no
  pgvector.

---

## 10. Arquitectura propuesta

### 10.1. Flujo

```mermaid
flowchart LR
  A[Docente publica material<br/>source_type=REPOSITORY + URL] --> B[COURSE_MATERIAL_PUBLISHED]
  B --> C[CourseMaterialListener<br/>valida host, flag y campos]
  C --> D[(rag_ingestion_jobs<br/>QUEUED)]
  D --> E[RagIngestionJobWorker<br/>SKIP LOCKED]
  E --> F[RepositoryExtractionPort]
  F --> G[GitHubRepositoryExtractionAdapter<br/>resuelve URL → commit SHA]
  G --> H{¿Markdown/texto?}
  H -->|sí| I[MarkdownExtractor<br/>secciones + ruta]
  H -->|PDF/Office| J[DocumentExtractionPort<br/>Tika/PDFBox]
  I --> K[List&lt;ExtractedPage&gt; + metadata]
  J --> K
  K --> L[RagMaterialIndexer.ingestText]
  L --> M[TextChunker + prefijo de cita]
  M --> N[EmbeddingPort<br/>lotes de 16]
  N --> O[(rag_documents + rag_chunks<br/>pgvector + FTS)]
  O --> P[MATERIAL_INDEXED<br/>outbox → llm.events]
```

### 10.2. Puerto propuesto

```java
// application/port/out o domain/rag (a definir según el estilo vigente)
public interface RepositoryExtractionPort {
    RepositorySnapshot extract(RepositoryRef ref); // ref: url canónica + token opcional + límites
}

public record RepositoryRef(String owner, String repo, String ref, String path) {}

public record RepositorySnapshot(
    String commitSha,
    String canonicalUrl,
    List<ExtractedPage> pages,       // texto por archivo/sección
    List<ExtractedFile> files,       // ruta, blobSha, tamaño, tipo, motivo de exclusión
    String license
) {}
```

> Los records concretos se ajustan al estilo del repo (dominio puro, sin Spring) y a los tipos
> existentes (`ExtractedPage`). No se implementan en el spike.

### 10.3. Principios

- **Un puerto, un adaptador:** GitHub es un proveedor; el dominio no lo conoce.
- **Sin dependencias nuevas en el MVP:** cliente HTTP existente (el que usan los adaptadores de
  descarga) + parser Markdown a decidir. Si se adopta una librería, requiere aprobación.
- **Reutilizar el indexador:** el adaptador entrega páginas; el resto del pipeline no se toca.
- **Fallback claro:** si GitHub no responde, el job reintenta con backoff; si el repo no existe o no
  hay permiso, falla sin reintentos infinitos.
- **Modo SIN IA:** el texto se indexa igual en `content_tsv`; el material sigue siendo recuperable
  por FTS aunque no haya embeddings.

---

## 11. Plan de medición

### 11.1. Repositorios de muestra

| Muestra | Perfil | Para qué |
|---|---|---|
| **R1 · Curado** | ~10–20 archivos Markdown, bien estructurado, con `docs/` | Caso feliz, calidad de citas |
| **R2 · Mediano** | ~100–300 archivos mixtos (`.md`, `.pdf`, imágenes) | Límites, selección, tarball |
| **R3 · Borde** | Repo privado, o inexistente, o con subdirectorio | Errores y permisos |

> Los repositorios deben ser **autorizados** y no contener datos personales. Registrar URL, commit
> SHA y fecha de la corrida.

### 11.2. Set de preguntas

- 15–20 preguntas cuya respuesta esté en un archivo y sección identificables.
- Incluir preguntas que cruzan dos archivos y preguntas cuya respuesta **no** está (para verificar
  abstención).
- Etiquetar: `pregunta → archivo + sección esperada`.

### 11.3. Métricas

| Métrica | Cómo se mide |
|---|---|
| Archivos descubiertos / indexados / excluidos | Conteo y motivos |
| Chunks generados | Conteo por archivo |
| recall@K | Top-K contiene el archivo/sección esperada |
| Calidad de cita | % de respuestas con `ruta + sección + commit` correctos |
| Latencia | P50/P95 por etapa |
| Costo | Requests, bytes, tokens de embedding |
| Idempotencia | Segunda corrida del mismo commit no duplica |
| Reingesta | Commit nuevo activa versión y retira la anterior |

### 11.4. Protocolo

1. Fijar commit SHA de cada muestra.
2. Correr la extracción y registrar el manifiesto de archivos (indexados/excluidos y por qué).
3. Indexar y correr el set de preguntas en modo `BOTH` y en modo `LEXICAL`.
4. Registrar resultados en una tabla por muestra y por modo.
5. Repetir la ingesta del mismo commit y verificar idempotencia.
6. Avanzar el repo a un commit nuevo (o simularlo) y verificar la reingesta.

Toda celda no medida queda `(a medir)` con su dueño y fecha.

---

## 12. Decisiones abiertas y bloqueantes

| # | Decisión | Opciones | Estado |
|---|---|---|---|
| **D1** | Nombre del origen | `REPOSITORY` vs. `GITHUB` | **Resuelta:** `REPOSITORY` (contrato v1.6.0) |
| **D2** | Mecanismo de obtención | Contents / tarball / raw / clon | **Resuelta:** API de contenidos + árbol recursivo (MVP) |
| **D3** | Metadata de cita | M1 / M2 / M3 / M4 | **Resuelta:** M3 implementada en `V186` (`source_path`/`source_revision`) |
| **D4** | Contrato de entrada | URL codificada vs. campos estructurados | **Resuelta:** objeto `repository` con `commit_sha` (v1.6.0) |
| **D5** | Indexar código fuente | Sí / no / solo lenguajes de la cátedra | **Resuelta:** opcional, flag `index-source-code` en `false` por defecto |
| **D6** | Imágenes y OCR dentro del repo | MVP / fase 2 | Fase 2 |
| **D7** | Repos privados | Solo públicos / privados con PAT | **Resuelta:** solo públicos; Cursos rechaza privados |
| **D8** | Reingesta incremental | Completa / diff por blob sha | MVP completa; fase 2 incremental |
| **D9** | Parser Markdown | Propio mínimo / librería | **Resuelta:** CommonMark (ya en `app/pom.xml`) |
| **D10** | Umbrales de calidad | Los actuales / por archivo agregado | A medir |
| **D11** | Tablas GFM | `commonmark-ext-gfm-tables` / degradar a texto | Abierta; extensión nueva requiere aprobación |

**Bloqueantes explícitos (actualizado 2026-10-24):**

- La migración de `V186` fue aprobada e implementada.
- El cambio de contrato v1.6.0 fue acordado con Tema 02 (issue #220).
- No se agregaron dependencias nuevas: CommonMark y JTokkit ya estaban en `app/pom.xml`.

---

## 13. Historias derivadas propuestas

> Quedan **propuestas**, sin cargar en Taiga (CA7). Estado al 2026-10-24.

| ID propuesto | Título | Alcance | Estado |
|---|---|---|---|
| **HU-R1** | Ingesta de material teórico desde repositorio de GitHub (Markdown + PDF) | `SourceType.REPOSITORY`, `V186`, adaptador, worker, flag, tests | **Implementada en la rama** |
| **HU-R2** | Cita verificable por archivo y revisión en el RAG | `source_path`/`source_revision` por chunk, contrato de respuesta, UI de cita | **Implementada en la rama** |
| **HU-R3** | Reingesta incremental por commit y diff de blobs | Comparación de árboles, reindexado selectivo, métricas | Fase 2 |
| **HU-R4** | OCR/visión de imágenes embebidas en repositorios | Descarga de imágenes relativas, `RagVisualIndexer`, límites | Fase 2 |
| **HU-R5** | Panel de operación del origen repositorio | Estado, motivos de exclusión, reintento, licencia | Pendiente |
| ~~Editor de Markdown / preflight / LEGACY~~ | — | — | **Descartadas (G2 = NO, A4/A6)** |

---

## 14. Riesgos y supuestos

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Citas ambiguas (muchos archivos con el mismo título) | Respuestas no verificables | Metadata de ruta/revisión (M3) |
| Rate limit de GitHub | Ingesta fallida o lenta | Token, tarball, límites, backoff |
| Repo gigante | Costo y memoria | Límites duros + selección por ruta/extensión |
| Token filtrado | Incidente de seguridad | Secreto rotable, redacción, auditoría |
| Licencia incompatible | Uso indebido de material | Registro de licencia + autorización del docente |
| Parser Markdown propio incompleto | Pérdida de estructura | Set de pruebas con casos reales; evaluar librería |
| Umbral de calidad rechaza repos legítimos | Material no indexado | Medir y ajustar por archivo, no por página |
| Acoplamiento a la API de GitHub | Cambios de proveedor | Puerto + adaptador intercambiable |
| Contenido con instrucciones maliciosas | Prompt injection | `instruction_suspect` + revisión |

**Supuestos:**

- El material es **teórico y autorizado**; no incluye datos personales ni exámenes.
- El docente puede indicar una **rama/tag/commit**; si no, se fija el commit de la rama por defecto.
- El pipeline actual de embeddings (768) y pgvector se mantiene sin cambios.
- La ingesta es asíncrona; el docente no espera la indexación en la request.

---

## 15. Material desde Cursos: Markdown editable y repositorios

Esta sección consolidó la ampliación de alcance a **material teórico en Markdown editable** y
**repositorios de GitHub**. Tema 02 respondió el 2026-10-24 y el alcance quedó recortado:

> **Resolución (2026-10-24).**
> - **G1 = SÍ:** el origen `REPOSITORY` está implementado y acordado en el contrato **v1.6.0**.
> - **G2 = NO:** **no habrá editor de Markdown**. Se descartan §15.1.2, §15.5 y la parte de
>   `supersedes_version`/edición de §15.1.
> - La **nomenclatura obligatoria** de §15.4, el preflight, el vocabulario de unidades y el modo
>   `LEGACY` **no se aplican**: la selección de archivos es una política interna de `llm-service`.
> - `unit`/`topic` se aceptan por compatibilidad y **no se aplican al RAG**.
> - `version` es monotónica **solo para `REPOSITORY`** (`n+1` al refrescar a un commit nuevo).
>
> La especificación vigente es el
> [contrato bilateral v1.6.0](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml)
> y el [registro del cambio](../../registro/2026-10-24-contrato-ingesta-repositorio-1.6.0.md). Lo que
> sigue se conserva como historial de la discusión, salvo donde se marca lo contrario.

Tema 02 es dueño del material; `llm-service` solo lo ingiere y lo indexa.

### 15.1. Payload propuesto del evento

El evento sigue siendo `COURSE_MATERIAL_PUBLISHED` (key `course_cohort_id`), con el contrato bilateral
**v1.6.0**. Se agregan:

- `source_type = REPOSITORY` para un repo de GitHub.
- `media_type = text/markdown` para un `.md` suelto, que sigue siendo `FILE`.
- `version` monotónica **solo para `REPOSITORY`** (1 en el alta, n+1 al refrescar a un commit nuevo).
- `title` (opcional) como nombre legible del material.

> **Descartado por G2 = NO:** `supersedes_version`, la edición con versión nueva y el editor de
> Markdown. `FILE`/`LINK`/`VIDEO` siguen con `version = 1`.

#### 15.1.1. Repositorio

```json
{
  "event_id": "0f0c9a2e-...",
  "event_type": "COURSE_MATERIAL_PUBLISHED",
  "event_version": 1,
  "timestamp": "2026-10-23T12:00:00Z",
  "producer": "courses-service",
  "payload": {
    "material_id": "8b1d...",
    "version": 1,
    "course_cohort_id": "5a2e...",
    "source_type": "REPOSITORY",
    "title": "Apuntes de Arquitectura",
    "url": "https://github.com/utn-frc/apuntes-arquitectura/tree/main/docs/02-arquitectura",
    "repository": {
      "provider": "GITHUB",
      "owner": "utn-frc",
      "repo": "apuntes-arquitectura",
      "ref": "main",
      "commit_sha": "9c1f2ab7e4d3...",
      "path": "docs/02-arquitectura",
      "license": "CC-BY-4.0"
    },
    "unit": "Unidad 2",
    "topic": "Arquitectura de software",
    "language": "es",
    "ownership": { "uploaded_by": "3c7d...", "owner_service": "courses-service" },
    "published_at": "2026-10-23T12:00:00Z"
  }
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `source_type` | Sí | `REPOSITORY` |
| `url` | Sí | URL canónica de GitHub; se valida host y se normaliza |
| `repository.provider` | Sí | `GITHUB` (permite otros proveedores a futuro) |
| `repository.owner` / `repo` | Sí | Segmentos válidos de GitHub |
| `repository.ref` | Sí | Rama, tag o SHA; si es rama, `llm-service` resuelve el SHA |
| `repository.commit_sha` | **Sí** (v1.6.0) | Cursos siempre lo envía; es la revisión que se indexa |
| `repository.path` | No | Subdirectorio; vacío = raíz del repo |
| `repository.license` | Opcional | La ausencia no bloquea; se usa la SPDX de la API si falta |
| `content_hash`, `size_bytes`, `media_type`, `file_name`, `object` | No | Un repo no tiene un único archivo |
| `version` | Sí | Para `REPOSITORY`, monotónica (n+1 al refrescar a un commit nuevo) |
| ~~`supersedes_version`~~ | — | **Descartado (G2 = NO)** |

#### 15.1.2. Markdown suelto

> **Descartado por G2 = NO.** No hay editor de Markdown ni edición versionada. Un `.md` subido como
> archivo sigue siendo `FILE`; `text/markdown` se mantiene en el enum de MIME para ese caso, sin
> `supersedes_version`.

Se reutiliza `FILE` para no agregar otro valor al `CHECK`; el tipo real viaja en `media_type`.

```json
{
  "event_id": "7d4e...",
  "event_type": "COURSE_MATERIAL_PUBLISHED",
  "event_version": 1,
  "timestamp": "2026-10-23T12:10:00Z",
  "producer": "courses-service",
  "payload": {
    "material_id": "1a9c...",
    "version": 1,
    "course_cohort_id": "5a2e...",
    "source_type": "FILE",
    "media_type": "text/markdown",
    "object": { "uri": "https://storage.../prefirmada" },
    "content_hash": "sha256:9f2c...",
    "size_bytes": 48213,
    "file_name": "02-arquitectura.md",
    "title": "Arquitectura de software",
    "unit": "Unidad 2",
    "topic": "Arquitectura",
    "language": "es",
    "ownership": { "uploaded_by": "3c7d...", "owner_service": "courses-service" },
    "published_at": "2026-10-23T12:10:00Z"
  }
}
```

Reglas:

- `content_hash` y `size_bytes` son obligatorios: permiten detectar ediciones sin cambios reales y
  validar integridad.
- `object.uri` es una URL prefirmada de lectura, como en cualquier `FILE`; no se registra en logs.
- `file_name` no lleva separadores de ruta (el contrato ya lo exige).
- El editor **no** manda el contenido inline en el evento: el Markdown vive en el storage de Cursos.

#### 15.1.3. Edición y baja

> **Editor descartado (G2 = NO).** Solo aplican el alta (`version = 1`) y la baja. El refresh de un
> repositorio a un commit nuevo usa `version = n+1`; no hay edición de Markdown ni restauración.

| Acción del docente | Evento | Campos |
|---|---|---|
| Alta | `COURSE_MATERIAL_PUBLISHED` | `version = 1` |
| Refresh de repo a commit nuevo | `COURSE_MATERIAL_PUBLISHED` | `version = n+1`, `repository.commit_sha` nuevo |
| Baja | `COURSE_MATERIAL_RETIRED` | `material_id`, `version` vigente, `retired_by`, `retired_at` |

**Cambio de semántica:** hoy el contrato dice "`version`: en esta etapa siempre 1". Para el editor hay
que levantarlo a **monotónica** y acordarlo con Tema 02. Sin eso, dos ediciones se pisan y el
reversionado no existe.

### 15.2. Indexado y vectorizado: alternativas y optimización

#### 15.2.1. Lo que ya está disponible (sin dependencias nuevas)

| Necesidad | Pieza | Estado |
|---|---|---|
| Resolver URL y árbol | GitHub REST API (`/repos`, `/git/trees?recursive=1`, `/contents`) + Jackson (Spring Boot) | Disponible; solo hay que escribir el adaptador |
| Descargar archivos | Cliente HTTP de los adaptadores existentes + base64 de Contents API | Reutilizable |
| Fallback tarball/zipball | `commons-compress 1.28.0` (ya en `app/pom.xml`) | Disponible |
| Parsear Markdown | `org.commonmark:commonmark 0.30.0` (ya en `app/pom.xml`) | Disponible; hoy se usa en `SkillMarkdownSanitizer` |
| Tablas GFM | `commonmark-ext-gfm-tables` | **No está**; decisión D11 (agregar extensión o degradar tablas a texto) |
| Medir tokens | `com.knuddels:jtokkit 1.1.0` (ya en `app/pom.xml`) | Disponible; hoy se usa en el estimador de contexto |
| PDF/Office | `TikaDocumentExtractionAdapter` (Tika 3.2.2) | Reutilizable |
| OCR | `Tess4jOcrAdapter` | Reutilizable (fase 2 para imágenes del repo) |
| Chunking | `TextChunker` (caracteres, 1000/200/100) | Reutilizable; conviene envolverlo con secciones Markdown |
| Embeddings | `EmbeddingPort` + lotes de 16 | Reutilizable; ajustar lote |
| Índice | pgvector HNSW + `content_tsv` | Reutilizable |

**Conclusión:** no hace falta una librería de RAG para esto. `commonmark` da el AST y `jtokkit` da
los tokens; el resto ya está.

#### 15.2.2. Alternativas

| # | Enfoque | Pros | Contras | Veredicto |
|---|---|---|---|---|
| **A** | **Pipeline nativo**: `commonmark` → secciones → `TextChunker`/tokens → `EmbeddingPort` | Sin dependencias nuevas; control total; reutiliza todo; testeable | Hay que escribir el preproceso Markdown (~1 clase) | **Recomendado** |
| **B** | **LangChain4j** splitters (`DocumentSplitters`, `MarkdownHeaderTextSplitter`) | API conocida; splitters listos | El core de LangChain4j no está en `app`; agrega dependencia y una abstracción que duplica `EmbeddingPort`; menos control del chunk | Solo si se adopta LangChain4j como estándar |
| **C** | **Spring AI ETL** (`DocumentReader`/`TextSplitter`) | Integración con Spring; readers | Dependencia pesada; otro modelo de documentos; solapa con el pipeline | No |
| **D** | **Servicio externo** (Unstructured, LlamaHub, Firecrawl) | Extracción multiformato rápida | El material sale del entorno; costo y gobernanza; otro servicio que operar | No para material de cátedra |
| **E** | **Clon + script propio** (`git clone`, parser casero) | Control absoluto; incremental real | Operación de `git`/JGit; superficie y mantenimiento | Fase 2 si el volumen lo exige |

#### 15.2.3. Cómo optimizar de verdad

El costo no está en el algoritmo de chunking sino en **cuántas veces se embebe lo mismo**. Orden de
impacto:

1. **Incremental por archivo:** comparar el `blob sha` del árbol de Git y reindexar solo lo que
   cambió. Para Markdown editado, comparar `content_hash` y no reindexar si es igual.
2. **Chunking por estructura:** cortar por encabezados (`H1/H2`) antes de `TextChunker`; no partir
   tablas ni bloques de código. Un chunk = una sección coherente.
3. **Tamaño en tokens, no en caracteres:** usar `jtokkit` para apuntar a ~300–500 tokens con
   solapamiento del 10–15 %. Evita chunks que el modelo trunca o que diluyen la señal.
4. **Lotes de embeddings más grandes:** subir de 16 al máximo que permita el proveedor (32–64) y
   paralelizar con un pool acotado. Medir latencia y errores.
5. **Caché por hash de chunk:** si el texto no cambió, reutilizar el vector (tabla de caché o
   reutilización de `embedding` existente por `content_hash` + `embedding_model`).
6. **Deduplicar:** README repetidos, índices, badges y navegación no aportan recuperación.
7. **Recuperación híbrida real:** hoy `RagRetrievalService` despacha a vector **o** a léxico, no los
   fusiona. Para código y Markdown, la fusión RRF (vector + FTS) suele mejorar; es un cambio aparte,
   a medir, no un requisito del origen.
8. **Padre/hijo:** embeber secciones chicas (hijo) y devolver al LLM la sección padre completa. Mejora
   la respuesta sin embeber documentos enteros.

**Configuración inicial sugerida (a medir):** chunk 400 tokens, overlap 60, mínimo 80; lote 32;
máximo 200 archivos y 10 MB de texto por material; exclusiones de §4.1.

#### 15.2.4. Stack de decodificación, en una línea

```
GitHub API (árbol + blobs) → CommonMark (AST) → secciones + texto normalizado →
jtokkit (tokens) → TextChunker → EmbeddingPort (768) → pgvector + FTS
```

- **Binarios dentro del repo:** Tika/PDFBox y OCR, los adaptadores que ya existen.
- **No se usa un LLM para decodificar:** la extracción debe ser determinística, barata y repetible.
- **No se usa Python ni un servicio externo:** ADR-005 y la regla de no sacar material del entorno.
- **No se adopta LangChain4j, Spring AI ni una base vectorial nueva:** ya hay parser, tokenizador,
  chunker, embeddings y pgvector.
- **Única dependencia posible:** `commonmark-ext-gfm-tables` si se exige preservar tablas. Es una
  extensión del mismo CommonMark 0.30, no una librería nueva de RAG; igual requiere aprobación (§12).

### 15.3. Subcarpetas, unidades y consultas

#### 15.3.1. Modelo: un material, muchos archivos

**No** crear un `rag_documents` por archivo: multiplica versiones, activaciones y auditoría. Un repo
(o un Markdown) es **un material = un documento lógico**, con N chunks.

| Nivel | Dónde vive | Ejemplo |
|---|---|---|
| Material | `rag_documents` (una fila por versión) | "Apuntes de Arquitectura" |
| Archivo | `source_path` por chunk (columna nueva, D3) | `docs/02-arquitectura/01-intro.md` |
| Sección | `section_title` + jerarquía | `Unidad 2 > Introducción` |
| Revisión | `source_revision` (columna nueva) | `9c1f2ab7…` |
| Unidad/tema | `unit` / `topic` (ya existen) | `Unidad 2` / `Arquitectura` |

La carpeta **no** reemplaza a `unit`/`topic`: la carpeta da la ruta y la cita; `unit`/`topic` dan el
filtro pedagógico. Se pueden derivar de la estructura si el docente no los declara.

#### 15.3.2. Cómo mapear carpetas a unidades

> **Descartado (2026-10-24).** `unit`/`topic` no se aplican al RAG y la carpeta no se mapea a una
> unidad. La unidad pedagógica la resuelve Cursos con su sección del curso.

Orden de precedencia:

1. **Front matter** del Markdown (`unit`, `topic`, `order`) — manda.
2. **Convención de carpeta** (`docs/02-arquitectura/...` → `unit = "02-arquitectura"`).
3. **Evento** (`unit`/`topic` que manda Cursos) — para el material completo.

Ejemplo de árbol:

```
apuntes-arquitectura/
├── README.md
├── docs/
│   ├── 01-fundamentos/
│   │   ├── 01-introduccion.md
│   │   └── 02-patrones.md
│   └── 02-arquitectura/
│       ├── 01-capas.md
│       └── 02-hexagonal.md
└── assets/
    └── capas.png
```

#### 15.3.3. Almacenamiento y consultas

- El texto extraído y los embeddings viven en `rag_chunks` (ya existe). **No** se guarda una copia
  del repo ni del Markdown en `llm-service`: el original es de Cursos/GitHub.
- Para citar y filtrar por carpeta, `rag_chunks` necesita `source_path` y `source_revision`
  (decisión D3, requiere migración).
- Índice sugerido: `(document_id, source_path)` y, si se filtra seguido por unidad, `(document_id,
  unit)` o derivar `unit` del path en la consulta.
- Consulta típica del chat: `course_cohort_id` + documentos autorizados + (opcional) `unit` o
  prefijo de `source_path` + top-K vectorial o léxico. El filtro por carpeta debe aplicarse **en SQL**,
  no en el prompt.
- Para la vista del estudiante, el árbol de archivos se resuelve en Cursos/frontend con el repo
  original; `llm-service` puede exponer `source_path` en el listado de chunks, no el contenido
  completo del archivo.
- Si se necesita "ver el archivo citado", un endpoint de lectura por `document_id + path` es una
  historia aparte (contrato nuevo), no parte del indexado.

### 15.4. Reglas de nomenclatura del repositorio

> **Descartado como contrato (2026-10-24).** Tema 02 rechazó la nomenclatura bloqueante porque los
> docentes vinculan repositorios de código legítimos (`src/`, `docs/`, `app/`). No hay preflight, ni
> vocabulario de unidades, ni modo `LEGACY`. La selección de archivos es una política interna de
> `llm-service`: README de la raíz → `docs/**` → resto por ruta; hasta 200 archivos, 10 MB de texto y
> 5 MB por archivo. Lo que sigue se conserva como historial.

La convención **no es una sugerencia**: se valida en el alta y **bloquea la publicación** si no se
cumple. La validación vive en Cursos (feedback inmediato al docente) y `llm-service` la **repite de
forma defensiva** al consumir el evento, porque no confía en el emisor.

#### 15.4.1. Reglas duras (rechazan el archivo, la carpeta o el material)

| Alcance | Regla | Ejemplo válido | Ejemplo inválido |
|---|---|---|---|
| Raíz | Solo `README.md`, `docs/` y `assets/`; el resto se ignora | `README.md` | `pure con papas/` |
| Carpeta de contenido | `^\d{2}-[a-z0-9]+(-[a-z0-9]+)*$`, ≤ 40 caracteres | `02-arquitectura` | `pure con papas`, `Unidad 2`, `varios` |
| Archivo Markdown | `^\d{2}-[a-z0-9]+(-[a-z0-9]+)*\.md$` o `README.md` | `01-capas.md` | `Apuntes finales (2).md` |
| Assets | `^[a-z0-9]+(-[a-z0-9]+)*\.(png\|jpg\|jpeg\|webp)$` | `capas-hexagonal.png` | `imagen 1.PNG` |
| Profundidad | ≤ 4 niveles bajo la raíz | `docs/02-arquitectura/01-capas.md` | `docs/a/b/c/d/e.md` |
| Ruta | Sin `..`, rutas absolutas ni symlinks fuera del repo | `docs/02-arquitectura/` | `../../etc/passwd` |
| Excluidos | `.git/`, `node_modules/`, `dist/`, `build/`, `target/`, binarios no soportados | — | `node_modules/` |
| Licencia | Licencia declarada o autorización explícita | `CC-BY-4.0` | repo sin licencia |
| Contenido | Sin credenciales, claves ni datos personales | — | `.env`, `secretos.md` |

Además de la forma, se valida el **significado**: la carpeta debe corresponder a una **unidad real
del curso**. Cursos conoce el vocabulario de unidades, así que el nombre se compara contra
`NN-<slug del título de la unidad>`. `02-arquitectura` pasa si la unidad 2 se llama "Arquitectura";
`pure con papas` no corresponde a ninguna unidad y se rechaza aunque cumpla el regex.

#### 15.4.2. Nombres prohibidos

Aunque cumplan la forma, se rechazan los nombres vacíos de significado:

```
tmp, temp, pruebas, test, varios, cosas, basura, asdf, qwerty, pure-con-papas,
sin-titulo, nuevo, copia, final, final-final, definitivo, archivo, doc, docs2
```

La lista es corta a propósito: el control real es el **vocabulario de unidades**, no una denylist
infinita. Un nombre como `02-arquitectura` es válido porque la unidad existe; `02-cualquier-cosa` no.

#### 15.4.3. Front matter

Para que la unidad y el orden no dependan solo del nombre de la carpeta:

```yaml
---
title: Arquitectura hexagonal
unit: 02-arquitectura
topic: Puertos y adaptadores
order: 2
language: es
license: CC-BY-4.0
---
```

- `unit` debe coincidir con la carpeta; si no coincide, **error** (no se adivina cuál manda).
- `order` define el orden dentro de la unidad; si falta, se usa el prefijo numérico.
- `title` es el nombre visible en la cita; si falta, se deriva del `H1`.

#### 15.4.4. Dónde y cuándo se valida

```mermaid
flowchart LR
  A[Docente pega la URL] --> B[Cursos: preflight de estructura]
  B -->|válida| C[Publica COURSE_MATERIAL_PUBLISHED]
  B -->|inválida| D[Rechazo con lista de errores<br/>no se publica]
  C --> E[llm-service: revalida al consumir]
  E -->|válida| F[Indexa]
  E -->|inválida| G[MATERIAL_INDEXING_FAILED<br/>STRUCTURE_INVALID]
```

- **En Cursos:** al pegar el link o guardar el Markdown, un *preflight* recorre el árbol y devuelve
  `[{path, code, message}]`. Si hay errores, **no se publica** y el docente ve exactamente qué
  carpeta renombrar. Es más barato corregir antes que indexar y fallar después.
- **En llm-service:** la misma validación, por si el evento viene de un cliente viejo o manipulado.
  Si falla, el material termina en `MATERIAL_INDEXING_FAILED` con un motivo de estructura, sin
  reintentos infinitos.
- **En el reporte de calidad:** se listan archivos indexados, excluidos y el motivo de cada exclusión.

#### 15.4.5. Modo compatibilidad (solo para repos existentes)

Un repo de cátedra que ya está en uso puede no cumplir la convención. Para no romperlo:

- Se habilita un modo **`LEGACY` explícito por material** (no por defecto), que acepta carpetas sin
  prefijo numérico pero **sigue rechazando** rutas inseguras, nombres prohibidos y contenido no
  autorizado.
- En `LEGACY`, la unidad se toma del front matter o del evento; la carpeta solo aporta la ruta.
- El reporte marca cada archivo no conforme como advertencia, no como error.
- Un material nuevo entra en modo **`STRICT`** por defecto. Migrar de `LEGACY` a `STRICT` es una
  tarea del docente, no del indexador.

> **Por qué bloquear en el alta y no solo advertir:** si se indexa una carpeta llamada
> "pure con papas", el estudiante va a recibir citas con esa ruta y el filtro por unidad queda
> inservible. El costo de corregir el nombre es una edición; el costo de indexar basura es una
> limpieza de índice y una mala experiencia difícil de detectar.

### 15.5. Editor Markdown: alta, edición y baja

> **Descartado por G2 = NO (2026-10-24).** Cursos no construirá editor de Markdown en el alcance del
> TPI. `llm-service` no tiene trabajo pendiente por edición, `supersedes_version` ni retiro por
> edición. Lo que sigue se conserva como historial.

#### 15.5.1. Quién hace qué

| Responsabilidad | Dueño |
|---|---|
| Editor (UI), permisos y validación de docente | Cursos / frontend compartido |
| Guardar el `.md` en storage y su metadata | Cursos |
| Emitir eventos y garantizar orden | Cursos (outbox transaccional) |
| Extraer, chunkear, embeber, indexar, citar | `llm-service` |
| Mostrar estado de indexado | Cursos, con `MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED` |

`llm-service` **no** edita ni borra el material: es consumidor. Si se construyera un editor acá, se
duplicaría la fuente de verdad y el contrato de propiedad.

#### 15.5.2. Flujo

```mermaid
sequenceDiagram
  participant D as Docente
  participant C as Cursos
  participant S as Storage
  participant K as Kafka courses.events
  participant L as llm-service
  D->>C: Crear/editar Markdown
  C->>C: Validar permisos y lock optimista
  C->>S: Guardar .md + content_hash
  C->>K: COURSE_MATERIAL_PUBLISHED (version n+1)
  K->>L: Consume y encola job
  L->>L: Extrae, chunk, embeddings, indexa
  L-->>K: MATERIAL_INDEXED / MATERIAL_INDEXING_FAILED
  K-->>C: Actualiza estado en la UI
  D->>C: Eliminar material
  C->>K: COURSE_MATERIAL_RETIRED
  K->>L: Retiro lógico y auditoría
```

#### 15.5.3. Garantías que debe cumplir Cursos

1. **Outbox transaccional:** el guardado del material y el evento se confirman juntos. Sin esto se
   pierden ediciones.
2. **`event_id` único:** el consumidor ya deduplica en `llm.kafka_consumed_events`.
3. **`version` monotónica:** el indexador ya ignora versiones menores o iguales a la activa. Para
   ediciones hay que **levantar la restricción "siempre 1"** del contrato.
4. **`content_hash` obligatorio:** si el hash no cambió, `llm-service` no reindexa (edición cosmética
   o guardado sin cambios).
5. **`supersedes_version`:** permite descartar trabajos viejos en cola y no embeber una versión que ya
   fue reemplazada.
6. **`traceparent` y `X-Request-Id`:** ya son obligatorios; se propagan al job y al resultado.
7. **Baja lógica primero:** Cursos no borra el objeto hasta recibir (o dar por perdido) el resultado.

#### 15.5.4. Reversionado y concurrencia

- Cada edición crea una **versión nueva**; la anterior queda `RETIRED` y auditada en
  `rag_version_transitions`. No se borra físicamente.
- Si llegan `v2` y `v3` seguidas, el worker debe **coalescer**: indexar la última y marcar la anterior
  como obsoleta. Sin coalescencia se paga el embedding de una versión que nadie va a consultar.
- Si el docente borra y restaura, se publica una versión nueva (`n+2`); no se reutiliza el número.
- La edición concurrente se resuelve en Cursos con **lock optimista** (`If-Match`/`revision`); el
  último guardado gana y emite una versión nueva. `llm-service` no arbitra ediciones.

#### 15.5.5. Validación del Markdown

- En el editor: sanitizar HTML/scripts, bloquear enlaces peligrosos y secretos; reutilizar el patrón
  de `SkillMarkdownSanitizer` (CommonMark + reglas) del dominio de skills.
- En la ingesta: no confiar en el contenido; el pipeline ya marca `instruction_suspect` y el
  retrieval puede excluir sospechosos.
- Las imágenes referenciadas se resuelven contra el storage de Cursos; en el MVP se omiten del
  índice y se registran.

---

## 16. Referencias

- [`01 — Almacenamiento e ingesta`](01-almacenamiento-e-ingesta.md)
- [`03 — Operación y contrato de ingesta`](03-operacion-y-contrato-de-ingesta.md)
- [`04 — RAG comparado`](04-spike-automatizacion-de-rag.md)
- [`05 — Spec de ampliación del contrato de material`](05-spec-ampliacion-contrato-material.md)
- Ficha del spike: [`LLM-EP09-SPIKE-02`](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/spike-02-rag-repositorio-github.md)
- SDD de implementación: [`07 — SDD de ingesta de repositorios y Markdown`](07-sdd-implementacion-ingesta-repositorio-github.md)
- Código de referencia (rama actual):
  - `app/src/main/java/.../domain/rag/SourceType.java`
  - `app/src/main/java/.../application/service/RagMaterialIndexer.java`
  - `app/src/main/java/.../application/worker/RagIngestionJobWorker.java`
  - `app/src/main/java/.../infrastructure/rag/HtmlExtractionAdapter.java`
  - `app/src/main/resources/db/migration/V59__rag_link_video_materials.sql`
  - `app/src/main/resources/db/migration/V142__rag_lexical_index.sql`
- Documentación de GitHub (a verificar contra la versión vigente al implementar):
  - REST API — repositorios, contenidos, árboles y tarballs.
  - Fine-grained personal access tokens y límites de la API.
