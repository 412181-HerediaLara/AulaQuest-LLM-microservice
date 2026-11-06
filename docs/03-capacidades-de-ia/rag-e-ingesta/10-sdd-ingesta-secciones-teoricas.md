# SDD 10 — Ingesta RAG de Secciones Teóricas (HTML / Markdown)

> **Tipo de documento:** Specification-Driven Development (SDD) — especificación, arquitectura y plan de implementación.
> **Objeto:** Diseñar la ingesta, procesamiento, tokenización y vectorización del material teórico editorial provisto directamente en las secciones del curso (`source_type = "SECTION"`) hacia la base de datos vectorial de `llm-service` (RAG / `pgvector`).
> **Rama de trabajo:** `feature/rag-sections`.
> **Fecha:** 2026-11-04.
> **Estado:** **Propuesto — bloqueado por el gate G0** (aprobación de migración Flyway y confirmación de contrato con Cursos).
> **Formato:** Sigue el estándar de SDD del repositorio: hechos verificados, restricciones duras, alcance funcional, diseño guiado por el dominio (DDD - Domain-Driven Design), persistencia defensiva, unidades de trabajo (DAG), trazabilidad y quality gates.
> **Regla de oro:** Este documento **no ejecuta** DDL ni crea migraciones Flyway sin aprobación directa; las propone formalmente en el gate G0.

---

## Índice

1. [Punto de partida y restricciones duras](#1-punto-de-partida-y-restricciones-duras)
   - 1.1. Hechos verificados en este checkout
   - 1.2. Restricciones que condicionan el diseño
   - 1.3. Gate G0: aprobaciones previas requeridas
2. [Alcance funcional y criterios de aceptación](#2-alcance-funcional-y-criterios-de-aceptación)
3. [Arquitectura de la solución (DDD)](#3-arquitectura-de-la-solución-ddd)
   - 3.1. Vista de componentes y flujo asíncrono
   - 3.2. Modelo de Dominio (DDD: Agregados, Value Objects y Servicios de Dominio)
   - 3.3. Persistencia propuesta (Propuesta DDL Flyway)
   - 3.4. Consumo de Mensajería Kafka (courses.events)
   - 3.5. Pipeline de Extracción, Chunking y Vectorización
   - 3.6. Ciclo de Vida Editorial: Reemplazo Atómico (*Shadow Indexing*) y Retiro
4. [Plan de implementación SDD](#4-plan-de-implementación-sdd)
   - 4.1. Unidades de trabajo (Work Units)
   - 4.2. Grafo de Dependencias (DAG) y camino crítico
5. [Trazabilidad AC ↔ Unidades ↔ Pruebas](#5-trazabilidad-ac--unidades--pruebas)
6. [Gates de Calidad y Criterios de Aceptación Técnicos](#6-gates-de-calidad-y-criterios-de-aceptación-técnicos)
7. [Riesgos y mitigaciones](#7-riesgos-y-mitigaciones)
8. [Referencias](#8-referencias)

---

## 1. Punto de partida y restricciones duras

### 1.1. Hechos verificados en este checkout

| Hecho | Evidencia en el repositorio |
|---|---|
| Los orígenes actuales de material son solo 4: `FILE`, `LINK`, `VIDEO`, `REPOSITORY` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/rag/SourceType.java:9-18` |
| Los `CHECK` de base de datos en `rag_documents` y `rag_ingestion_jobs` restringen a esos 4 tipos | `app/src/main/resources/db/migration/V186__rag_repository_and_markdown.sql:5-11` |
| La cola interna `rag_ingestion_jobs` almacena punteros de descarga (`url`, `object_ref`, `source_path`), sin columna para texto crudo inline | `app/src/main/resources/db/migration/V59__rag_link_video_materials.sql:27-47`, `V89:13-18`, `V186:13-16` |
| La tabla `llm.rag_material_sections` ya persiste la relación material ↔ sección y orden de unidad | `app/src/main/resources/db/migration/V180__rag_material_sections.sql:7-12`, `V191:6-9` |
| `MaterialSectionRecorder` ya extrae `course_section_id`, `unit_section_id` y `unit_order` de `COURSE_MATERIAL_PUBLISHED` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/messaging/kafka/consumer/MaterialSectionRecorder.java:33-52` |
| Existen extractores probados y operativos para HTML (`HtmlDocumentExtractionAdapter`) y Markdown (`MarkdownExtractionAdapter`) | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/infrastructure/rag/HtmlDocumentExtractionAdapter.java:16-43`, `.../markdown/MarkdownExtractionAdapter.java:34-50` |
| El listener de Kafka ya tiene soporte completo para bajas con `COURSE_MATERIAL_RETIRED` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/messaging/kafka/consumer/CourseMaterialListener.java:704-730` |
| `RagMaterialIndexer` soporta reemplazo atómico mediante *Shadow Indexing* sin caída de servicio | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/RagMaterialIndexer.java:225-274` |
| El worker despacha la extracción mediante un `switch` exhaustivo sobre `job.sourceType()` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/worker/RagIngestionJobWorker.java:492-500` |

### 1.2. Restricciones que condicionan el diseño

1. **Diseño Guiado por el Dominio (DDD - Domain-Driven Design):**
   - **Bounded Context:** Delimitación clara entre el contexto editorial de Cursos (`courses-service`) y el contexto de IA/RAG (`llm-service`).
   - **Aggregate Root (`RagIngestionJob`):** Encapsula el ciclo de vida de ingesta, protegiendo invariantes de transición de estado y consistencia del material.
   - **Value Objects (`SectionContent`, `Format`, `SourceType`):** Inmutables por definición, validan sus invariantes intrínsecas desde su creación.
   - **Domain Service (`SectionMaterialExtractor`):** Lógica pura de normalización, limpieza y evaluación de umbrales de calidad sin acoplamiento a infraestructura.
   - **Anti-Corruption Layer (ACL):** Consumidor Kafka (`CourseMaterialListener`) que traduce los eventos de integración externos a agregados y comandos internos.
2. **Las Bases de Datos son Sagradas (AGENTS.md §3.1):**
   - Prohibido crear migraciones Flyway o alterar esquemas sin confirmación explícita del usuario.
   - El script de migración se define en este SDD a modo de propuesta defensiva para el gate G0.
3. **Flujo Unidireccional (*Fire-and-Forget*):**
   - Cursos emite eventos de hechos de dominio sin esperar confirmación ni reconciliación síncrona.
   - `llm-service` es autónomo en la gestión de reintentos, fallos y almacenamiento de vectores.
4. **Trazabilidad Mandatoria:**
   - Propagación de `traceparent` (W3C Trace Context) y `X-Request-Id` en logs (MDC) y jobs de la cola interna.
5. **Quality Gates Inviolables (AGENTS.md §3.6):**
   - Checkstyle y PMD sin supresiones ni relajaciones. Cobertura mínima obligatoria: **≥ 90%**.

### 1.3. Gate G0: Aprobaciones previas requeridas

| Gate | Descripción | Responsable | Estado |
|---|---|---|---|
| **G0.1** | Confirmación del contrato de eventos (`source_type: "SECTION"`, `section_content`) | Equipo Cursos (Tema 02) | En propuesta |
| **G0.2** | Autorización explícita para la migración Flyway `V213` en `llm-service` | Usuario / Tech Lead | Aprobado |

---

## 2. Alcance funcional y criterios de aceptación

### Criterios de Aceptación (AC)

- **AC-1 (Recepción de Alta/Edición):** El consumidor Kafka (`CourseMaterialListener`) procesa eventos `COURSE_MATERIAL_PUBLISHED` con `source_type == "SECTION"`, validando la presencia de `section_content.text` y `section_content.format` (`HTML` o `MARKDOWN`).
- **AC-2 (Encolado Resiliente con Texto Inline):** El contenido textual de la sección (hasta 100.000 caracteres) se persiste junto con su formato en la cola interna `llm.rag_ingestion_jobs` para que el worker `SKIP LOCKED` procese y reintente sin depender de descargas HTTP/S3.
- **AC-3 (Extracción Polimórfica):** El worker de ingesta reconoce `SourceType.SECTION` y delega la extracción según el formato indicado:
  - Si es `HTML`: invoca `HtmlDocumentExtractionAdapter` (Jsoup) segmentando encabezados y limpiando tags estructurales.
  - Si es `MARKDOWN`: invoca `MarkdownExtractionAdapter` (CommonMark) segmentando por jerarquía de encabezados (`#`, `##`).
- **AC-4 (Vectorización y Almacenamiento RAG):** El texto extraído se procesa en el pipeline RAG estándar (`RagMaterialIndexer`), generando chunks con embeddings en `llm.rag_chunks` y registrando el documento en `llm.rag_documents` bajo la partición `course_cohort_id`.
- **AC-5 (Retiro y Vaciado):** El evento `COURSE_MATERIAL_RETIRED` desactiva de forma atómica e inmediata la versión previa del material en `llm.rag_documents`, marcándola como no citable.
- **AC-6 (Actualización de Metadatos de Sección):** Al recibir el evento, se invocan los adaptadores de `llm.rag_material_sections` para persistir la asociación con `course_section_id`, `unit` y `unit_order`.
- **AC-7 (Idempotencia y Manejo de Errores):** Eventos duplicados o con versiones ya indexadas son ignorados sin fallar; secciones vacías o con texto inválido son enviadas a dead-letter con causa tipificada (`invalid_published`).

---

## 3. Arquitectura de la solución

### 3.1. Vista de componentes y flujo asíncrono

```mermaid
flowchart TD
    subgraph Kafka["Broker Kafka (courses.events)"]
        EventPub["COURSE_MATERIAL_PUBLISHED\nsource_type = 'SECTION'"]
        EventRet["COURSE_MATERIAL_RETIRED"]
    end

    subgraph AdapterIn["adapter/in/messaging (Kafka)"]
        Listener["CourseMaterialListener"]
        SecRec["MaterialSectionRecorder"]
    end

    subgraph PersistenceQueue["Cola Interna (SKIP LOCKED)"]
        JobTable[("llm.rag_ingestion_jobs\n(con inline_content & inline_format)")]
        SecTable[("llm.rag_material_sections")]
    end

    subgraph WorkerApp["application/worker"]
        Worker["RagIngestionJobWorker"]
    end

    subgraph ExtractionInfra["infrastructure/rag"]
        HtmlExt["HtmlDocumentExtractionAdapter\n(Jsoup)"]
        MdExt["MarkdownExtractionAdapter\n(CommonMark)"]
    end

    subgraph PipelineRAG["application/service"]
        Indexer["RagMaterialIndexer"]
        Embedder["EmbeddingInvocationService"]
        VectorDB[("llm.rag_documents\nllm.rag_chunks (pgvector)")]
    end

    EventPub --> Listener
    EventRet --> Listener
    Listener -->|Registra sección y orden| SecRec
    SecRec --> SecTable
    Listener -->|Encola trabajo| JobTable

    JobTable -->|Claim diferido| Worker
    Worker -->|Formato HTML| HtmlExt
    Worker -->|Formato MARKDOWN| MdExt
    HtmlExt --> Indexer
    MdExt --> Indexer
    Indexer --> Embedder
    Embedder --> VectorDB
```

---

### 3.2. Modelo de Dominio (DDD: Agregados, Value Objects y Servicios de Dominio)

#### 1. Extensión del Enum `SourceType`:
```java
package ar.edu.utn.frc.tup.piv.llm.domain.rag;

public enum SourceType {
  FILE,
  LINK,
  VIDEO,
  REPOSITORY,
  SECTION // Material teórico provisto inline en secciones de Cursos
}
```

#### 2. Value Object para Contenido de Sección:
```java
package ar.edu.utn.frc.tup.piv.llm.domain.rag;

public record SectionContent(Format format, String text) {
  public enum Format {
    HTML,
    MARKDOWN
  }
}
```

#### 3. Adaptación de `RagIngestionJob.Source`:
Extender el record inmutable para admitir el contenido y formato inline:
```java
public record Source(
    String contentId,
    SourceType sourceType,
    String url,
    String transcriptUrl,
    int version,
    Correlation correlation,
    String objectRef,
    String contentHash,
    String mediaType,
    String fileName,
    Long sizeBytes,
    String unit,
    String topic,
    String language,
    String sourceRef,
    String sourcePath,
    String license,
    String resolvedRevision,
    UUID uploadedBy,
    String inlineContent, // Nuevo: texto de la sección
    String inlineFormat   // Nuevo: HTML o MARKDOWN
)
```

---

### 3.3. Persistencia propuesta (Propuesta DDL Flyway)

> [!WARNING]
> La siguiente migración no se creará en el repositorio hasta obtener la confirmación del usuario para el Gate G0.2.

**Archivo propuesto:** `V213__rag_source_type_section.sql`
```sql
-- Soporte para ingesta de secciones teóricas (source_type = 'SECTION').
-- 1. Ampliar CHECK constraints en rag_documents y rag_ingestion_jobs:
ALTER TABLE llm.rag_documents DROP CONSTRAINT rag_documents_source_type_check;
ALTER TABLE llm.rag_documents ADD CONSTRAINT rag_documents_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY', 'SECTION'));

ALTER TABLE llm.rag_ingestion_jobs DROP CONSTRAINT rag_ingestion_jobs_source_type_check;
ALTER TABLE llm.rag_ingestion_jobs ADD CONSTRAINT rag_ingestion_jobs_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY', 'SECTION'));

-- 2. Columnas en la cola interna para persistir el payload de texto inline:
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS inline_content TEXT,
  ADD COLUMN IF NOT EXISTS inline_format VARCHAR(16);
```

---

### 3.4. Consumo de Mensajería Kafka (`courses.events`)

En [`CourseMaterialListener.java`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/messaging/kafka/consumer/CourseMaterialListener.java):
1. **Validación de descriptor:**
   - Si `source_type == "SECTION"`, se valida:
     - `material_id` y `course_cohort_id` UUIDs válidos.
     - `version >= 1`.
     - `section_content` presente, con `text` no nulo ni en blanco (límite: 100.000 caracteres).
     - `section_content.format` coincidente con `HTML` o `MARKDOWN`.
     - Si falta alguno de estos invariantes, se deriva a dead-letter (`"invalid_published"`).
2. **Registro de Ubicación de Sección:**
   - Llamada a `sections.record(payload, courseCohortId, materialId)`.
   - Se alimenta `llm.rag_material_sections` con `course_section_id`, `unit_section_id` y `unit_order`.
3. **Encolado de Ingesta:**
   - Se crea `RagIngestionJob.Source` con `inlineContent` e `inlineFormat`.
   - Invocación a `materialIngestion.enqueue(courseCohortId, source)`.

---

### 3.5. Pipeline de Extracción, Chunking y Vectorización

En [`RagIngestionJobWorker.java`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/worker/RagIngestionJobWorker.java):
```java
private Extraction extract(RagIngestionJob job) {
  return switch (job.sourceType()) {
    case FILE -> fileExtractor.extract(job);
    case LINK -> new Extraction(List.of(new ExtractedPage(1, urlExtraction.extractMainText(job.url()))), null);
    case VIDEO -> new Extraction(List.of(new ExtractedPage(1, extractVideo(job))), null);
    case REPOSITORY -> extractRepository(job);
    case SECTION -> extractSection(job);
  };
}

private Extraction extractSection(RagIngestionJob job) {
  String content = job.source().inlineContent();
  String format = job.source().inlineFormat();
  if (content == null || content.isBlank()) {
    throw new IngestionQualityBelowThresholdException("Contenido de sección vacío", List.of("EMPTY_SECTION"));
  }
  List<ExtractedPage> pages = "HTML".equalsIgnoreCase(format)
      ? htmlDocumentExtractor.extract(content.getBytes(StandardCharsets.UTF_8))
      : markdownExtractor.extract(content, null, null);
  return new Extraction(pages, null);
}
```
El pipeline posterior invoca a [`RagMaterialIndexer`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/RagMaterialIndexer.java):
- `TextChunker` divide las páginas en fragmentos balanceados respetando párrafos y títulos.
- `EmbeddingInvocationService` calcula vectores de dimensión 768 por lotes.
- Se persisten los vectores en `llm.rag_chunks` y el documento en `llm.rag_documents`.

---

### 3.6. Ciclo de Vida Editorial: Reemplazo Atómico (*Shadow Indexing*) y Retiro

1. **Alta inicial ($v_1$):** El documento se indexa y se marca `active = true`.
2. **Edición ($v_1 \to v_2$):**
   - Si Cursos emite `COURSE_MATERIAL_RETIRED (v1)` seguido de `COURSE_MATERIAL_PUBLISHED (v2)`:
     - `RETIRED` apaga $v_1$ (`active = false`).
     - Al procesarse $v_2$, se indexa y se activa.
   - Si Cursos emite directamente `COURSE_MATERIAL_PUBLISHED (v2)`:
     - `RagMaterialIndexer` activa **Shadow Indexing**: indexa $v_2$ como inactivo y realiza un switch transaccional (`writeOrYield`), apagando $v_1$ y encendiendo $v_2$ sin ventana de indisponibilidad.
3. **Baja / Vaciado:**
   - Al vaciarse o borrarse la sección, `COURSE_MATERIAL_RETIRED` desactiva el material definitivamente.

---

## 4. Plan de implementación SDD

### 4.1. Unidades de trabajo (Work Units)

- **U01 — Modelo de Dominio y Contratos Internos:**
  - Agregar `SECTION` a `SourceType`.
  - Crear `SectionContent` en `domain/rag`.
  - Actualizar `RagIngestionJob.Source` y constructores de compatibilidad.
- **U02 — Persistencia y Repositorio de Jobs:**
  - Preparar migración Flyway `V213__rag_source_type_section.sql` (Gate G0.2).
  - Actualizar `RagIngestionJobRepository`: soporte para guardar y leer `inline_content` e `inline_format`.
- **U03 — Adaptador de Entrada (Consumer Kafka):**
  - Actualizar `CourseMaterialListener` para reconocer y validar `source_type == SECTION`.
  - Invocar `MaterialSectionRecorder` para persistencia en `rag_material_sections`.
  - Mapear y encolar el trabajo con texto inline.
- **U04 — Worker de Ingesta y Extractores:**
  - Inyectar extractores HTML y Markdown en `RagIngestionJobWorker`.
  - Implementar rama `case SECTION -> extractSection(job)`.
  - Manejo de reintentos y descarte a dead-letter ante errores de parseo.
- **U05 — Desacoplamiento de Reportes de Resultado:**
  - Ajustar `RagIngestionFailureReporter.reportsResultToCourses(...)` para que no intente publicar resultados de conciliación a Cursos para `SECTION`, respetando el modelo *fire-and-forget*.
- **U06 — Pruebas Unitarias y de Integración (Quality Gate):**
  - Test unitario de `CourseMaterialListener` con payloads de sección (HTML y Markdown).
  - Test unitario de `RagIngestionJobWorker` para `SECTION`.
  - Test de integración con Testcontainers (`RagSectionIngestionIT`): simular publicación en Kafka y validar filas y embeddings en PostgreSQL.

### 4.2. Grafo de Dependencias (DAG) y camino crítico

```mermaid
flowchart TD
    G0["Gate G0 (Aprobaciones)"] --> U01["U01: Dominio SourceType"]
    G0 --> U02["U02: Flyway V213 + Repository"]
    U01 --> U03["U03: Kafka Listener (CourseMaterialListener)"]
    U02 --> U03
    U01 --> U04["U04: Worker Ingesta (RagIngestionJobWorker)"]
    U02 --> U04
    U04 --> U05["U05: FailureReporter (Fire-and-forget)"]
    U03 --> U06["U06: Tests Unitarios e Integración"]
    U04 --> U06
    U05 --> U06
```

---

## 5. Trazabilidad AC ↔ Unidades ↔ Pruebas

| Criterio de Aceptación | Unidades | Pruebas de Verificación |
|---|---|---|
| **AC-1 (Recepción Kafka)** | U01, U03 | `CourseMaterialListenerSectionTest` |
| **AC-2 (Encolado Inline)** | U01, U02 | `RagIngestionJobRepositoryIT` |
| **AC-3 (Extracción Polimórfica)** | U04 | `RagIngestionJobWorkerSectionTest` |
| **AC-4 (Vectorización RAG)** | U04, U06 | `RagSectionIngestionIT` |
| **AC-5 (Retiro y Vaciado)** | U03 | `CourseMaterialListenerTest` |
| **AC-6 (Metadatos de Sección)** | U03 | `MaterialSectionRecorderTest` |
| **AC-7 (Idempotencia y Errores)** | U03, U04 | `RagIngestionJobStatesIT` |

---

## 6. Gates de Calidad y Criterios de Aceptación Técnicos

Antes de dar por finalizada la implementación o abrir un PR:

```bash
git diff --check
./mvnw clean compile
./mvnw test -Dtest=CourseMaterialListenerSectionTest,RagIngestionJobWorkerSectionTest
./mvnw verify
./mvnw jacoco:report
```

- **Cobertura Jacoco:** $\ge 90\%$ obligatoria en todas las clases modificadas/creadas.
- **Checkstyle:** 0 violaciones con `.code_quality/checkstyle_rules.xml`.
- **PMD:** 0 advertencias con `.code_quality/pmd_rules.xml`.

---

## 7. Riesgos y mitigaciones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Sección con payload HTML de gran tamaño (>100 KB) | Consumo excesivo de memoria en la cola interna | Se valida tope de 100.000 caracteres en el listener; se descarta a dead-letter si lo supera. |
| HTML con sintaxis corrupta o tags no balanceados | Falla en el extractor Jsoup | `HtmlTextCleaner.parse(...)` es tolerante a fallos y normaliza el DOM automáticamente. |
| Ingesta concurrente de múltiples versiones ($v_1, v_2$) | Condiciones de carrera en la base de datos | Locks transaccionales en PostgreSQL (`pg_advisory_xact_lock` por cohorte y material) en `RagIngestionJobRepository`. |

---

## 8. Referencias

- Documento de diseño técnico de Cursos: `tpi-course/develop/docs/rag-secciones-diseno-tecnico.md`.
- Contrato AsyncAPI base de materiales: `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`.
- Directrices operativas de calidad y arquitectura: `AGENTS.md`.
