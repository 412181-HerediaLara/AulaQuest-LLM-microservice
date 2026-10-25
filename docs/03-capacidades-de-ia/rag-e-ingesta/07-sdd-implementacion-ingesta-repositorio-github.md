# SDD 07 — Implementación de ingesta RAG para repositorios de GitHub y Markdown editable

> **Tipo de documento:** Specification-Driven Development (SDD) — especificación, arquitectura y plan
> de implementación.
> **Objeto:** llevar a código el origen `REPOSITORY` y el material Markdown (`text/markdown`) definidos
> en el [spike 06](06-spike-rag-repositorio-github.md) y en la ficha
> [`LLM-EP09-SPIKE-02`](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/spike-02-rag-repositorio-github.md).
> **Rama de trabajo:** `feature/ep09-rag-repositorio-github`.
> **Fecha:** 2026-10-24.
> **Estado:** **Propuesto — bloqueado por el gate G0** (aprobación de contrato, migración y
> dependencias). No se implementa nada hasta que G0 se cierre.
> **Formato:** sigue el SDD de referencia
> [`11 — Arquitectura del Workbench y Plan SDD`](../golden-set-y-calibracion/11-arquitectura-workbench-frontend-plan-sdd-agente-5.md):
> hechos verificados, alcance, AC, unidades de trabajo, DAG, trazabilidad, gates y verificación.
> **Regla de oro:** este documento **no crea** migraciones, contratos ni dependencias. Los propone y
> los marca como bloqueantes. El push lo hace una persona.

> **Actualización 2026-10-24 — resuelto.** La issue #220 cerró el gate G0 con Tema 02: G1 = SÍ
> (`REPOSITORY` acordado en el contrato **v1.6.0**), G2 = NO (sin editor de Markdown). Se descartan
> la nomenclatura obligatoria, el preflight, `LEGACY`, `unit`/`topic` como filtro y
> `supersedes_version`. Las secciones 1.3, AC-3, AC-5, AC-7 y 3.6 quedan **superadas** por el
> [registro del cambio](../../registro/2026-10-24-contrato-ingesta-repositorio-1.6.0.md); la
> implementación vigente está en la rama. Se conserva el resto como historial del diseño.

---

## Índice

1. [Punto de partida y restricciones duras](#1-punto-de-partida-y-restricciones-duras)
   - 1.1. Hechos verificados en este checkout
   - 1.2. Restricciones que condicionan el diseño
   - 1.3. Gate G0: aprobaciones previas
2. [Alcance funcional y criterios de aceptación](#2-alcance-funcional-y-criterios-de-aceptación)
3. [Arquitectura de la solución](#3-arquitectura-de-la-solución)
   - 3.1. Vista de componentes
   - 3.2. Dominio y contratos internos
   - 3.3. Persistencia propuesta
   - 3.4. Contrato con Cursos (propuesta 1.6.0)
   - 3.5. Propagación de ruta y revisión hasta la cita
   - 3.6. Validación de estructura y nomenclatura
   - 3.7. Modo SIN IA y límites
4. [Plan de implementación SDD](#4-plan-de-implementación-sdd)
   - 4.1. Unidades de trabajo
   - 4.2. DAG y camino crítico
5. [Trazabilidad AC ↔ unidades ↔ pruebas](#5-trazabilidad-ac--unidades--pruebas)
6. [Gates y preguntas abiertas](#6-gates-y-preguntas-abiertas)
7. [Estrategia de verificación y quality gate](#7-estrategia-de-verificación-y-quality-gate)
8. [Riesgos y mitigaciones](#8-riesgos-y-mitigaciones)
9. [Trabajo descubierto y fuera de alcance](#9-trabajo-descubierto-y-fuera-de-alcance)
10. [Referencias](#10-referencias)

---

## 1. Punto de partida y restricciones duras

### 1.1. Hechos verificados en este checkout

| Hecho | Evidencia |
|---|---|
| Los orígenes son `FILE`, `LINK`, `VIDEO`; no existe `REPOSITORY` | `domain/rag/SourceType.java:7-14` |
| `LINK` es una sola página HTML a profundidad 0; no recorre árboles | `domain/rag/UrlExtractionPort.java:6-12`, `infrastructure/rag/HtmlExtractionAdapter.java:17-20` |
| El worker tiene un `switch` exhaustivo por `SourceType` | `application/worker/RagIngestionJobWorker.java:416-424` |
| El listener también tiene un `switch` exhaustivo (`externalEnabled`) | `messaging/kafka/consumer/CourseMaterialListener.java:426-432` |
| Los `CHECK` de `source_type` sólo admiten `FILE`, `LINK`, `VIDEO` | `db/migration/V59__rag_link_video_materials.sql:15-17,30` |
| `rag_chunks` no guarda ruta de archivo ni revisión | `db/migration/V28__tutor_conversations_and_rag.sql:47-60`, `V142` |
| `rag_documents` tiene `source_url`, `content_hash`, `object_ref`, `unit`, `topic` | `V59`, `V69`, `V97` |
| `text/markdown` **no** está en los 12 MIME admitidos | `domain/rag/SupportedMediaTypes.java:50-61` |
| La validación de firma saltea los tipos de texto | `domain/rag/DocumentUploadValidator.java:117-137` |
| CommonMark 0.30 ya es dependencia de `app` | `app/pom.xml:14-15` |
| jtokkit 1.1.0 ya es dependencia de `app` | `app/pom.xml:12` |
| `commons-compress 1.28.0` ya está para Tika | `app/pom.xml:49-53` |
| El indexador acepta texto sin binario y hashea el texto | `application/service/RagMaterialIndexer.java:166-287,435-459` |
| Los lotes de embedding son de 16 y la dimensión es 768 | `RagIngestionService.java:63-65`, `V28:57` |
| El retrieval usa vector **o** léxico; no fusiona | `application/service/RagRetrievalService.java:60-78` |
| El contrato bilateral dice que `version` es "siempre 1" | `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml:244` |
| El resultado terminal ya devuelve `version` | `…material-ingestion.asyncapi.yaml:329-343` |
| Los códigos de fallo son ocho y cerrados | `domain/rag/MaterialIndexingFailureReason.java:7-27` |
| La rama no tiene cambios de código de esta feature | `git status` limpio al iniciar el SDD |

### 1.2. Restricciones que condicionan el diseño

- **Java 21 + Spring Boot 3.x, arquitectura hexagonal** (`domain` sin Spring; `application` orquesta;
  `adapter` implementa).
- **Nada de DDL sin instrucción explícita.** La migración de §3.3 es una **propuesta**; no se crea
  hasta cerrar G0.
- **Nada de cambios de contrato sin acuerdo con Tema 02.** La propuesta 1.6.0 de §3.4 no se aplica
  hasta G0.
- **Nada de dependencias nuevas sin aprobación.** El MVP no las necesita; la única posible es
  `commonmark-ext-gfm-tables` (decisión D11 del spike).
- **Quality gate inviolable:** Checkstyle, PMD y cobertura ≥ 90 %; `./mvnw verify` es el gate real.
- **Trazabilidad obligatoria:** `traceparent` y `X-Request-Id` en cabeceras, logs, jobs y eventos.
- **Sin `git push`:** el agente commitea solo si se lo piden; publica una persona.
- **Compatibilidad hacia atrás:** los materiales `FILE`/`LINK`/`VIDEO` no cambian de comportamiento.

### 1.3. Gate G0: aprobaciones previas

| # | Aprobación | Dueño | Qué desbloquea | Estado |
|---|---|---|---|---|
| **G0.1** | Contrato bilateral v1.6.0: `REPOSITORY`, `text/markdown`, `repository.*` | Tema 02 + equipo de contratos | U00, U05 | ✅ Acordado (issue #220) |
| **G0.2** | Migración `V186`: `CHECK` + `source_revision` + `source_path` + índices | Dueño de datos / revisión del repo | U02 | ✅ Implementada |
| **G0.3** | Nombre del origen (`REPOSITORY`) y semántica de `version` | Equipo RAG + Tema 02 | U01 | ✅ `REPOSITORY`; `version` monotónica solo para repos |
| **G0.4** | Modo `LEGACY` y política de nomenclatura obligatoria | Producto + docentes | U01 | ❌ Descartado (A4/A6) |
| **G0.5** | `commonmark-ext-gfm-tables` (opcional) | Quien apruebe dependencias | U04 | ⛔ Pendiente |
| **G0.6** | Repos privados en alcance (token) o solo públicos | Seguridad + producto | U03 | ✅ Solo públicos |

> Sin G0 no se escribe código de producción. Lo único que puede avanzar es el análisis y los tests de
> concepto descartables.

---

## 2. Alcance funcional y criterios de aceptación

### 2.1. Historias

**US-R1 — Repositorio como material teórico**
> Como docente, quiero publicar desde Cursos un repositorio de GitHub (o un subdirectorio) con material
> teórico en Markdown, PDFs o documentos, para que el tutor responda sobre ese material citando
> `repo · ruta · sección · commit`.

**US-R2 — Markdown editable**
> Como docente, quiero crear, editar y dar de baja archivos Markdown desde la plataforma, para que el
> RAG refleje siempre la última versión sin reindexar de más ni duplicar material.

### 2.2. Criterios de aceptación

| AC | Criterio | Origen |
|---|---|---|
| **AC-1** | Con `llm.rag.sources.repository-enabled=true`, un `COURSE_MATERIAL_PUBLISHED` con `source_type=REPOSITORY` se valida (host GitHub, `owner/repo`, `ref`, `path`) y se encola; con el flag en `false` se rechaza con motivo explícito. | Spike §7, §8 |
| **AC-2** | El adaptador resuelve `ref` → **commit SHA** y persiste la revisión; indexa Markdown, PDF y Office del subdirectorio; cada chunk queda asociado a `source_path` y `source_revision`. | Spike §3, §5 |
| **AC-3** | ~~La estructura se valida en el alta y de nuevo al consumir: `NN-slug`, kebab-case, unidad real, profundidad ≤ 4, nombres prohibidos.~~ **Superado (2026-10-24):** la nomenclatura no bloquea. `llm-service` aplica una selección interna determinista (README → `docs/**` → ruta; 200 archivos, 10 MB de texto, 5 MB por archivo) y reporta los excluidos con motivo. | Spike §15.4 (histórico) |
| **AC-4** | Un `.md` cargado como `FILE` + `media_type=text/markdown` se extrae con CommonMark, conserva jerarquía de encabezados, código y (si se aprueba D11) tablas; no se ejecuta HTML ni scripts. | Spike §15.1, §15.2 |
| **AC-5** | ~~Las subcarpetas se mapean a `unit`/`topic`.~~ **Superado (2026-10-24):** `unit`/`topic` no se aplican al RAG; el retrieve filtra por `course_cohort_id` y, opcionalmente, prefijo de `source_path` en SQL. | Spike §15.3 (histórico) |
| **AC-6** | Mismo commit y mismo `content_hash` no reindexan; un commit nuevo activa versión nueva y retira la anterior con auditoría. | Spike §6, §15.5 |
| **AC-7** | ~~Alta/edición/baja de Markdown desde Cursos: `version` monotónica, `supersedes_version`...~~ **Descartado (G2 = NO, 2026-10-24):** no hay editor ni `supersedes_version`; `FILE`/`LINK`/`VIDEO` siguen con `version = 1` y `REPOSITORY` usa `n+1` al refrescar a un commit nuevo. | Spike §15.5 (histórico) |
| **AC-8** | Límites duros (archivos, bytes, profundidad, tiempo) y errores clasificados: 404, 403/401, 429, timeout. Los transitorios reintentan con backoff; los permanentes van a dead-letter sin bucle. | Spike §8, §9 |
| **AC-9** | Seguridad: allowlist de hosts GitHub, `OutboundUrlGuard`, sin IP privadas, sin `..`/symlinks, token nunca en logs/jobs/eventos/dead-letter. | Spike §8 |
| **AC-10** | Modo SIN IA: el texto se indexa en `content_tsv`; la recuperación léxica funciona sin embeddings y sin red. | Spike §10 |
| **AC-11** | Contratos: AsyncAPI/OpenAPI se actualizan **solo** tras G0.1; los tests de conformidad (`MaterialIngestionContractConformanceTest`, `CourseMaterialIngestionAsyncApiContractTest`) quedan verdes. | AGENTS §3 |
| **AC-12** | Observabilidad: `traceparent`/`X-Request-Id` se propagan al job y al resultado; se registran métricas por etapa (fetch, extracción, chunking, embeddings) y el reporte de archivos excluidos. | AGENTS §2 |
| **AC-13** | La cita de retrieval incluye `source_path` y `source_revision` cuando existen; el contrato de `DocumentChunkResponse` lo refleja. | Spike §5 |
| **AC-14 (negativo)** | La implementación no agrega dependencias no aprobadas, no cambia el comportamiento de `FILE`/`LINK`/`VIDEO`, no crea migraciones sin G0.2 y no filtra material fuera del entorno. | AGENTS §3 |
| **AC-15** | Gate final: `./mvnw verify` verde, cobertura ≥ 90 %, Checkstyle y PMD sin cambios de reglas, prueba focalizada por unidad. | AGENTS §6 |

### 2.3. Fuera de alcance de esta implementación

- El **editor** y la UI de Cursos: los construye el frontend/Cursos; acá solo se consume el evento.
- La vista de árbol del repositorio para el alumno (endpoint nuevo): historia aparte.
- Reingesta **incremental por blob** (fase 2; el MVP reindexa el material completo acotado).
- OCR/visión de imágenes embebidas en Markdown (fase 2).
- Indexación de código fuente (`.java`, `.ts`): decisión D5, fuera del MVP.
- Repos privados: solo si G0.6 los aprueba.
- Cambios en el motor de embeddings o en la base vectorial.

---

## 3. Arquitectura de la solución

### 3.1. Vista de componentes

```mermaid
flowchart LR
  subgraph Cursos
    E[COURSE_MATERIAL_PUBLISHED<br/>source_type=REPOSITORY o FILE+text/markdown]
  end
  E --> L[CourseMaterialListener<br/>valida y encola]
  L --> Q[(rag_ingestion_jobs)]
  Q --> W[RagIngestionJobWorker]
  W -->|REPOSITORY| R[RepositoryExtractionPort]
  R --> GH[GitHubRepositoryExtractionAdapter]
  GH --> API[GitHub REST API<br/>trees + contents]
  GH --> TB[Tarball fallback<br/>codeload]
  W -->|FILE text/markdown| MD[MarkdownExtractionAdapter]
  W -->|FILE PDF/Office| TK[TikaDocumentExtractionPort]
  R --> MD
  MD --> P[List&lt;ExtractedPage&gt;<br/>texto + sourcePath + revision]
  TK --> P
  P --> IX[RagMaterialIndexer.ingestText]
  IX --> CH[TextChunker + secciones]
  CH --> EM[EmbeddingPort 768]
  EM --> DB[(rag_documents + rag_chunks<br/>pgvector + FTS)]
  DB --> RT[RagRetrievalService]
  RT --> CITA[Cita: repo · ruta · sección · commit]
```

### 3.2. Dominio y contratos internos

**Enum**
- `SourceType.REPOSITORY`.

**Value objects nuevos (dominio puro, sin Spring)**

```java
public record RepositoryRef(
    String owner, String repo, String ref, String path) {}

public record RepositorySnapshot(
    String commitSha,
    String canonicalUrl,
    String license,
    List<RepositoryFile> files) {}

public record RepositoryFile(
    String path,          // relativo al repo
    String blobSha,       // sha del blob de Git
    String mediaType,     // text/markdown, application/pdf, ...
    long sizeBytes,
    String exclusionReason // null si se indexa
) {}
```

**Reglas de dominio (implementadas)**
- `RepositoryFileSelector`: selección determinista (README → `docs/**` → ruta), allowlist de
  extensiones, exclusiones, profundidad y límites; reporta los excluidos con motivo.
- `RepositoryLimits`: máximo de archivos (200), texto (10 MB), por archivo (5 MB) y profundidad (10).
- `SupportedMediaTypes`: allowlist de MIME (incluye `text/markdown`).

> **Histórico:** `RepositoryStructureValidator`, `RepositoryStructureRules`, `StructureReport` y
> `StructureMode` (`STRICT`/`LEGACY`) se retiraron el 2026-10-24: la nomenclatura no bloquea.

**Propagación de metadata**
- `ExtractedPage` agrega `sourcePath` y `sourceRevision` como componentes opcionales, con
  **constructores sobrecargados** para no romper los ~98 usos existentes (2 y 3 argumentos).
- `DocumentChunk.Location` agrega `sourcePath` y `sourceRevision`, con constructores de
  compatibilidad (3 y 4 argumentos).
- `TextChunker` copia `page.sourcePath()`/`page.sourceRevision()` a cada chunk.
- `PgVectorStoreAdapter` persiste y lee las columnas nuevas.
- `RagChatService` usa `sourcePath` en la cita cuando está presente; si no, conserva el formato actual.

### 3.3. Persistencia propuesta

> **Propuesta para G0.2. No crear el archivo `V186__*.sql` hasta que se apruebe.** El número `V186`
> debe verificarse contra el próximo libre al momento de implementar (hoy el máximo es `V183`: V181–V183 ya están tomadas por open-answer y créditos).

```sql
-- Propuesta: ampliar orígenes y agregar metadata de archivo/revisión.
ALTER TABLE rag_documents DROP CONSTRAINT rag_documents_source_type_check;
ALTER TABLE rag_documents ADD CONSTRAINT rag_documents_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY'));

ALTER TABLE rag_ingestion_jobs DROP CONSTRAINT rag_ingestion_jobs_source_type_check;
ALTER TABLE rag_ingestion_jobs ADD CONSTRAINT rag_ingestion_jobs_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY'));

ALTER TABLE rag_ingestion_jobs
  ADD COLUMN source_ref VARCHAR(255),
  ADD COLUMN source_path TEXT;

ALTER TABLE rag_documents
  ADD COLUMN source_revision VARCHAR(64),
  ADD COLUMN license VARCHAR(64);

ALTER TABLE rag_chunks
  ADD COLUMN source_path TEXT,
  ADD COLUMN source_revision VARCHAR(64);

CREATE INDEX rag_chunks_source_path_idx ON rag_chunks (document_id, source_path);
```

**Por qué cada columna**

| Columna | Para qué |
|---|---|
| `rag_ingestion_jobs.source_ref` | Conservar la rama/tag/SHA pedida aunque la URL se purgue |
| `rag_ingestion_jobs.source_path` | Subdirectorio solicitado, sin parsear la URL otra vez |
| `rag_documents.source_revision` | Commit realmente indexado (reproducibilidad) |
| `rag_documents.license` | Evidencia de autorización/licencia |
| `rag_chunks.source_path` | Cita exacta por archivo |
| `rag_chunks.source_revision` | Cita exacta por revisión |

**Compatibilidad:** las columnas son nullable; los materiales existentes no cambian. El índice es
nuevo y no bloquea escrituras existentes.

**Sin tabla nueva en el MVP.** Si en fase 2 se necesita el manifiesto de archivos (blob sha, estado,
motivo de exclusión), se agrega `rag_material_files`; no ahora.

### 3.4. Contrato con Cursos (propuesta 1.6.0)

> **Propuesta para G0.1.** No editar `docs/contracts/**` hasta el acuerdo con Tema 02.

**Cambios en `COURSE_MATERIAL_PUBLISHED`**

| Campo | Tipo | Obligatorio | Regla |
|---|---|---|---|
| `source_type` | enum | Sí | Agregar `REPOSITORY` |
| `media_type` | enum | Para Markdown | Agregar `text/markdown` |
| `version` | integer | Sí | Para `FILE`/`LINK`/`VIDEO`, 1; para `REPOSITORY`, monotónica (n+1 al refrescar a un commit nuevo) |
| `title` | string | No | Nombre legible del material |
| `repository` | object | Para `REPOSITORY` | `provider`, `owner`, `repo`, `ref`, `commit_sha` (obligatorio), `path?`, `license?` |
| `url` | string | Sí para `REPOSITORY` | URL canónica de GitHub |

**Reglas condicionales nuevas**

```yaml
- if:
    properties: { source_type: { const: REPOSITORY } }
  then:
    required: [url, repository]
    not:
      anyOf:
        - required: [object]
        - required: [content_hash]
        - required: [size_bytes]
        - required: [file_name]
- if:
    properties:
      source_type: { const: FILE }
      media_type: { const: text/markdown }
  then:
    required: [object, content_hash, size_bytes, file_name]
```

**Impacto en otros artefactos**
- `docs/contracts/llm-service.asyncapi.yaml` (enum y documentación).
- `docs/contracts/llm-service.openapi.yaml` (enum `source_type` en `RagDocumentView` y
  `RagIngestionJob`; campos nuevos en `DocumentChunkResponse`).
- `MaterialIngestionContractConformanceTest` y `CourseMaterialIngestionAsyncApiContractTest`.
- El contrato bilateral mantiene la compatibilidad: sin `source_type`, sigue siendo `FILE`.

**Resultado de fallo:** en el MVP, una estructura inválida se mapea a `INVALID_FILE` (código ya
existente) con detalle interno `STRUCTURE_INVALID`. Agregar un código nuevo al enum es una decisión
aparte (D12) y no es necesaria para arrancar.

### 3.5. Propagación de ruta y revisión hasta la cita

Cadena mínima:

```
RepositoryFile.path
  → ExtractedPage.sourcePath
    → DocumentChunk.Location.sourcePath
      → rag_chunks.source_path
        → DocumentChunkResponse.source_path
          → cita del tutor
```

Lo mismo con `sourceRevision` (commit SHA).

**Compatibilidad:** `ExtractedPage` y `DocumentChunk.Location` son records; se agregan componentes
con constructores sobrecargados para que los usos existentes sigan compilando. La cita actual
(`documento · página · sección`) se mantiene cuando `sourcePath` es null.

### 3.6. Validación de estructura y nomenclatura

> **Superado (2026-10-24).** No hay preflight, nomenclatura obligatoria ni `LEGACY`. La selección de
> archivos es una política interna de `llm-service`: `RepositoryFileSelector` (README → `docs/**` →
> ruta; límites de 200 archivos, 10 MB de texto y 5 MB por archivo) y el manifiesto con motivos de
> exclusión. Se conserva el texto siguiente como historial.

**Dos momentos, una sola regla**

1. **Preflight en Cursos (fuera de este repo):** valida el árbol antes de publicar y bloquea el
   evento. Es la experiencia del docente; no se implementa acá.
2. **Defensa en `llm-service`:** `RepositoryStructureValidator` corre al consumir y antes de indexar.
   Si falla, el job no se encola o termina en fallo permanente, según el punto de validación.

**Reglas (resumen; detalle en spike §15.4)**

- Carpeta: `^\d{2}-[a-z0-9]+(-[a-z0-9]+)*$`, ≤ 40, profundidad ≤ 4.
- Archivo: `^\d{2}-[a-z0-9]+(-[a-z0-9]+)*\.md$` o `README.md`.
- Unidad real: `NN-<slug del título de la unidad>` contra el vocabulario de Cursos.
- Prohibidos: `tmp`, `varios`, `pruebas`, `cosas`, `pure-con-papas`, etc.
- `LEGACY`: solo por material, con advertencias; nunca para rutas inseguras.

**Dónde se aplica en el código**

- `CourseMaterialListener`: validación temprana de forma (host, owner/repo, ref, path) antes de
  encolar; si falla, rechazo explícito.
- `RagIngestionJobWorker` / `GitHubRepositoryExtractionAdapter`: validación del árbol ya descargado
  (profundidad, nombres, extensiones, tamaños). Un archivo inválido se excluye con motivo; una
  carpeta inválida en modo `STRICT` invalida el material.
- Reporte de calidad: lista de indexados/excluidos con `code` y `message`.

### 3.7. Modo SIN IA y límites

- El texto extraído se escribe igual en `content_tsv`; el modo léxico no depende de GitHub ni de
  embeddings en el momento de la consulta.
- La ingesta sí requiere red para GitHub. Si el repo no está disponible, el material no se indexa y
  se reintenta según la política vigente.
- Límites configurables (nuevas properties):
  - `llm.rag.repository.max-files` (default 200)
  - `llm.rag.repository.max-text-bytes` (default 10 MB)
  - `llm.rag.repository.max-file-bytes` (default 5 MB)
  - `llm.rag.repository.max-depth` (default 4)
  - `llm.rag.repository.timeout` (default PT30S)
  - `llm.rag.sources.repository-enabled` (default `false`)

---

## 4. Plan de implementación SDD

### 4.1. Unidades de trabajo

> Corte **contrato primero**: cada unidad deja su contrato (record/puerto/DTO) antes de la
> implementación y sus pruebas. Horas tentativas, a confirmar.

| ID | Unidad | Objetivo | Archivos principales | Depende de | AC | Prueba focalizada | h |
|---|---|---|---|---|---|---|---:|
| **U00** | Contratos y G0 | Cerrar G0.1–G0.6; dejar el diff de AsyncAPI/OpenAPI y la migración aprobados | `docs/contracts/**` (propuesta), `V186` (propuesta) | — | AC-1, AC-11 | Revisión de contrato; `MaterialIngestionContractConformanceTest` | 4 |
| **U01** | Dominio | `SourceType.REPOSITORY`, `SupportedMediaTypes` con `text/markdown`, `RepositoryRef`, límites, `ExtractedPage` con metadata | `domain/rag/**` | U00 | AC-3, AC-4, AC-5, AC-13 | `RepositoryFileSelectorTest`, `MarkdownSectionSplitterTest`, `ExtractedPageTest` | 8 |
| **U02** | Persistencia | Migración aprobada, columnas nuevas, repositorios y `PgVectorStoreAdapter` | `db/migration/V186`, `adapter/out/persistence/**` | U01 | AC-2, AC-5, AC-6, AC-13 | `RagDocumentRepositoryIT`, `PgVectorStoreAdapterIT` | 8 |
| **U03** | Adaptador GitHub | URL canónica, árbol, contents, tarball fallback, límites, errores, token | `infrastructure/rag/github/**` | U01 | AC-1, AC-2, AC-8, AC-9 | `GitHubRepositoryExtractionAdapterTest` (WireMock), `GitHubUrlTest` | 14 |
| **U04** | Extracción Markdown | CommonMark → secciones, código, tablas (D11), delegación de PDF/Office | `infrastructure/rag/markdown/**` | U01 | AC-3, AC-4 | `MarkdownExtractionAdapterTest`, `MarkdownSectionSplitterTest` | 10 |
| **U05** | Integración worker/listener | `switch`, flag, enqueue, `RagIngestionJob` con `sourceRef`/`sourcePath`, validaciones | `CourseMaterialListener`, `RagIngestionJobWorker`, `RagSourceProperties`, `application.yml` | U02, U03, U04 | AC-1, AC-2, AC-7, AC-8 | `CourseMaterialListenerTest`, `RagIngestionJobWorkerTest` | 10 |
| **U06** | Resultado, retrieval y cita | Filtro de resultados, failure reason, `DocumentChunkResponse`, cita del chat | `RagIngestionFailureReporter`, `RagIngestionJobRepository`, `RagChatService`, DTOs | U05 | AC-7, AC-10, AC-13 | `RagIngestionFailureReporterTest`, `RagChatServiceTest` | 6 |
| **U07** | Pruebas y gate | Unitarias, IT con Testcontainers/WireMock, contrato, E2E, cobertura | `app/src/test/**` | U06 | AC-11, AC-12, AC-15 | Suite completa + `./mvnw verify` + `jacoco:report` | 14 |
| **Total** | | | | | | | **74** |

### 4.2. DAG y camino crítico

```
U00 (G0)
  │
U01 (dominio)
  ├──────────────┬──────────────┐
U02 (persist.)  U03 (GitHub)   U04 (Markdown)
  │              │              │
  └──────┬───────┴──────┬───────┘
         U05 (worker/listener)
              │
         U06 (resultado/cita)
              │
         U07 (tests/gate)
```

**Camino crítico:** `U00 → U01 → U03 → U05 → U06 → U07` (~56 h).
**Paralelizable:** `U02` y `U04` una vez cerrado `U01`.

### 4.3. Orden de commits sugerido

1. `feat(rag): agrega el origen REPOSITORY y la metadata de archivo/revisión` (U01+U02).
2. `feat(rag): extrae material teórico desde repositorios de GitHub` (U03).
3. `feat(rag): extrae Markdown con CommonMark y lo rutea en la ingesta` (U04).
4. `feat(rag): integra REPOSITORY y text/markdown en el listener y el worker` (U05).
5. `feat(rag): cita la ruta y la revisión del repositorio en la recuperación` (U06).
6. `test(rag): cubre la ingesta de repositorios y Markdown editable` (U07).

Sin `Co-Authored-By`, sin push.

---

## 5. Trazabilidad AC ↔ unidades ↔ pruebas

| AC | U00 | U01 | U02 | U03 | U04 | U05 | U06 | U07 | Prueba |
|---|---|---|---|---|---|---|---|---|---|
| AC-1 | ✓ | | | ✓ | | ✓ | | ✓ | `CourseMaterialListenerTest`, `GitHubUrlTest` |
| AC-2 | | ✓ | ✓ | ✓ | ✓ | ✓ | | ✓ | `RepositoryIngestionFlowIT` |
| AC-3 | | ✓ | | ✓ | ✓ | ✓ | | ✓ | `RepositoryFileSelectorTest` |
| AC-4 | | ✓ | | | ✓ | ✓ | | ✓ | `MarkdownExtractionAdapterTest` |
| AC-5 | | ✓ | ✓ | | | ✓ | | ✓ | `RagMaterialIndexerTest`, `PgVectorStoreAdapterIT` |
| AC-6 | | | ✓ | ✓ | | ✓ | | ✓ | `RagIngestionIdempotencyIT` |
| AC-7 | ✓ | | ✓ | | | ✓ | ✓ | ✓ | `RagVersioningRegressionIT` |
| AC-8 | | | | ✓ | | ✓ | | ✓ | `RagIngestionRetryFlowIT` |
| AC-9 | | ✓ | | ✓ | | | | ✓ | `GitHubRepositoryExtractionAdapterTest` |
| AC-10 | | | | | | ✓ | ✓ | ✓ | `RagLexicalIndexIT` |
| AC-11 | ✓ | | | | | ✓ | | ✓ | `CourseMaterialIngestionAsyncApiContractTest` |
| AC-12 | | | | ✓ | | ✓ | ✓ | ✓ | IT de eventos/outbox |
| AC-13 | | ✓ | ✓ | | | | ✓ | ✓ | `RagChatServiceTest`, `RagVersionEndpointsIT` |
| AC-14 | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | Revisión + gate |
| AC-15 | | | | | | | | ✓ | `./mvnw verify`, `jacoco:report` |

---

## 6. Gates y preguntas abiertas

### 6.1. Gates de avance

| Gate | Cuándo | Evidencia mínima |
|---|---|---|
| **G0** | Antes de código | Contrato 1.6.0 acordado; migración aprobada; flags y dependencias decididas |
| **G1** | Fin U01+U02 | Compila; dominio y persistencia con tests; migración aplicada en Testcontainers |
| **G2** | Fin U03+U04 | Adapter GitHub con WireMock; Markdown con CommonMark; casos 404/403/429/timeout |
| **G3** | Fin U05+U06 | Evento `REPOSITORY` → job → chunks; cita con ruta/revisión; edición/baja |
| **G4** | Cierre | `./mvnw verify` + `jacoco:report` + cobertura ≥ 90 % + Checkstyle/PMD |

### 6.2. Preguntas que requieren decisión

| # | Pregunta | Dueño | Default propuesto |
|---|---|---|---|
| Q1 | ¿`REPOSITORY` o `GITHUB` como valor? | Equipo RAG | `REPOSITORY` |
| Q2 | ¿`repository` como objeto anidado o campos planos? | Tema 02 | Objeto anidado |
| Q3 | ¿`version` monotónica desde 1? | Tema 02 | Sí |
| Q4 | ¿Se agregan `source_path`/`source_revision` a chunks? | Datos | Sí (sin ellas no hay cita) |
| Q5 | ¿`license` obligatoria? | Producto | Recomendada; sin licencia no indexar |
| Q6 | ¿Tablas GFM? | Equipo RAG | Extensión aprobada o degradar a texto |
| Q7 | ¿Repos privados? | Seguridad | Solo públicos en MVP |
| Q8 | ¿`LEGACY` por material? | Producto | Sí, explícito |
| Q9 | ¿Código fuente? | Producto | No en MVP |
| Q10 | ¿Nuevo código de fallo `STRUCTURE_INVALID`? | Tema 02 | No; mapear a `INVALID_FILE` |
| Q11 | ¿Límite de archivos/bytes? | Operación | 200 / 10 MB / 5 MB |
| Q12 | ¿Reingesta incremental? | Operación | Fase 2 |

---

## 7. Estrategia de verificación y quality gate

### 7.1. Comandos obligatorios

```bash
# Baseline de calidad
test -f .code_quality/checkstyle_rules.xml
test -f .code_quality/pmd_rules.xml
rg -n "maven-checkstyle-plugin|maven-pmd-plugin" pom.xml

# Compilación y pruebas focalizadas
./mvnw clean compile
./mvnw test -Dtest=RepositoryFileSelectorTest
./mvnw test -Dtest=GitHubRepositoryExtractionAdapterTest
./mvnw test -Dtest=CourseMaterialListenerTest
./mvnw test -Dtest=RagIngestionJobWorkerTest

# Gate completo
./mvnw verify
./mvnw jacoco:report
git diff --check
```

### 7.2. Pruebas nuevas mínimas

| Tipo | Clase | Qué cubre |
|---|---|---|
| Unitaria | `GitHubUrlTest` | URL canónica, `tree`/`blob`, rechazo de otros hosts, refs con `/` |
| Unitaria | `RepositoryFileSelectorTest` | orden determinista, profundidad, exclusiones, límites, código opcional |
| Unitaria | `MarkdownSectionSplitterTest` | encabezados, código, tablas, secciones vacías |
| Unitaria | `MarkdownExtractionAdapterTest` | HTML/script, UTF-8, BOM, archivo vacío |
| Unitaria | `RepositoryRefTest` | `owner/repo`, ref, path, validaciones |
| WireMock | `GitHubRepositoryExtractionAdapterTest` | árbol, contents, 404/403/429, límites, tarball |
| Unitaria | `CourseMaterialListenerTest` | `source_type`, flag, validaciones, `version` |
| Unitaria | `RagIngestionJobWorkerTest` | `case REPOSITORY`, delegación, errores |
| IT | `RepositoryIngestionFlowIT` | evento → job → chunks con `source_path` |
| IT | `RepositoryVersioningIT` | mismo commit idempotente; commit nuevo retira anterior |
| IT | `RepositoryQualityIT` | estructura inválida → fallo, sin chunks |
| Contrato | `CourseMaterialIngestionAsyncApiContractTest` | enum y reglas condicionales 1.6.0 |
| E2E | `RepositoryChatIT` | consulta → cita `repo · ruta · sección · commit` |

### 7.3. Escenarios de aceptación E2E

1. **Feliz:** repo público con 10 Markdown → evento → chunks → consulta → cita correcta.
2. **Subcarpeta:** `/tree/main/docs/02-arquitectura` → solo esa unidad.
3. **404:** repo inexistente → `OBJECT_NOT_FOUND`, sin reintentos infinitos.
4. **403:** repo privado sin token → `OBJECT_ACCESS_DENIED`.
5. **429:** rate limit → backoff y reintento; luego éxito.
6. **Estructura inválida:** `pure con papas/` → rechazo con `path + code + message`.
7. **Idempotencia:** mismo commit dos veces → sin duplicados.
8. **Commit nuevo:** `X → Y` → nueva versión activa, anterior `RETIRED`.
9. **Markdown editado:** `v1 → v2` → activa `v2`; hash igual → no reindexa.
10. **Baja/restauración:** `RETIRED` → lógica; restaurar → `v3`.
11. **SIN IA:** sin embeddings, retrieval léxico devuelve el material.
12. **Aislamiento:** consulta de otra cohorte no ve el repo.

### 7.4. Gate de cierre

Un cambio no está listo si:

- `./mvnw verify` falla o la cobertura < 90 %;
- Checkstyle/PMD se “arreglaron” cambiando reglas, supresiones o umbrales;
- falta la prueba focalizada de la unidad;
- no se probó el caso exitoso **y** los errores esperables (validación, 403/404, 429, timeout);
- se tocó `docs/contracts/**` o una migración sin G0;
- hay un `git push` del agente.

---

## 8. Riesgos y mitigaciones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Rate limit de GitHub | Ingesta fallida o lenta | Token de lectura, tarball, límites, backoff |
| Repo gigante | Memoria/costo | Límites duros + selección por ruta/extensión |
| Estructura inválida | Citas basura | Preflight en Cursos + revalidación defensiva |
| Migración no aprobada | Bloqueo de U02 | G0.2 antes de escribir código |
| Contrato desalineado | Rechazos en producción | Tests de conformidad + acuerdo 1.6.0 |
| `version` no monotónica | Ediciones pisadas | Cambio de semántica en contrato + tests de orden |
| Token filtrado | Incidente | Secreto rotable, redacción, auditoría |
| Tablas Markdown degradadas | Pérdida de contenido | D11 + test de tablas |
| Chunks sin ruta | Cita ambigua | AC-13 + migración + test E2E |
| Fuga de material | Incumplimiento | Sin servicios externos; solo GitHub API/tarball |

---

## 9. Trabajo descubierto y fuera de alcance

- **Preflight de estructura en Cursos:** es de otro repo; acá se documenta el contrato de error
  (`path`, `code`, `message`) para que ambos lados coincidan.
- **UI de árbol del repo para el alumno:** endpoint nuevo, historia aparte.
- **Reingesta incremental por blob sha:** fase 2.
- **OCR de imágenes:** fase 2.
- **Código fuente:** decisión D5, fuera del MVP.
- **Repos privados:** solo con G0.6.
- **Tablas GFM:** D11; si no se aprueba, se indexan como texto plano y se documenta la limitación.
- **Nuevo código de fallo:** D12; el MVP reutiliza `INVALID_FILE`.

---

## 10. Referencias

- [Spike 06 — RAG sobre material teórico en repositorios de GitHub](06-spike-rag-repositorio-github.md)
- [Ficha LLM-EP09-SPIKE-02](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/spike-02-rag-repositorio-github.md)
- [01 — Almacenamiento e ingesta](01-almacenamiento-e-ingesta.md)
- [03 — Operación y contrato de ingesta](03-operacion-y-contrato-de-ingesta.md)
- [04 — RAG comparado](04-spike-automatizacion-de-rag.md)
- [05 — Spec de ampliación del contrato de material](05-spec-ampliacion-contrato-material.md)
- [SDD de referencia — Workbench](../golden-set-y-calibracion/11-arquitectura-workbench-frontend-plan-sdd-agente-5.md)
- Contrato bilateral vigente:
  `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` (1.5.0)
- Código relevante:
  - `app/src/main/java/.../domain/rag/SourceType.java`
  - `app/src/main/java/.../domain/rag/SupportedMediaTypes.java`
  - `app/src/main/java/.../domain/rag/ExtractedPage.java`
  - `app/src/main/java/.../domain/rag/DocumentChunk.java`
  - `app/src/main/java/.../application/worker/RagIngestionJobWorker.java`
  - `app/src/main/java/.../application/service/RagMaterialIndexer.java`
  - `app/src/main/java/.../messaging/kafka/consumer/CourseMaterialListener.java`
  - `app/src/main/resources/db/migration/V59__rag_link_video_materials.sql`
  - `app/src/main/resources/db/migration/V183__credential_funds_movement_order.sql` (última migración vigente al 2026-10-24)
