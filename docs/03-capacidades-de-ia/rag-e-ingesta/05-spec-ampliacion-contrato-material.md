# Spec — Ampliación del contrato de ingesta de material con Cursos (multiformato + LINK/VIDEO propuestos)

> **Tipo:** especificación de implementación (engineering spec).
> **Épica / historia:** EP-09 · `LLM-EP09-H05` (ingesta por referencia autorizada).
> **Rama de trabajo:** `fix/ep09-ampliar-contrato-rag` (base `origin/develop`).
> **Contrato ejecutable:** [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml).
> **Insumo de diseño:** [04 — Spike: automatización de RAG](04-spike-automatizacion-rag-deterministico.md) §12.6 y §12.7.
> **Estado:** en implementación en una sola rama (opción A de §11). La migración `V141` y la dependencia WEBP fueron aprobadas por el dueño del cambio (`AGENTS.md` §3).
>
> **Correcciones posteriores a la propuesta (2026-10-15):**
> 1. **Sí hace falta una migración** (contradice D7 y §7 originales). `rag_ingestion_jobs.media_type` es `VARCHAR(64)` (`V89`), pero los MIME de Office son más largos: `.docx` 71, `.pptx` 73 y `.xlsx` 65 caracteres. En el server un `.docx` real falló en el insert. `V141__rag_ingestion_jobs_media_type_length.sql` lo lleva a `VARCHAR(255)`.
> 2. **Un error de base no pierde el evento:** el consumidor de `courses.events` tiene su propio manejador de errores Kafka (`CourseMaterialKafkaConfiguration`). Un dato rechazado va a `event_dead_letter`; una base caída se reintenta.
> 3. **Descarga al recibir (nuevo):** la URL prefirmada vence a los 30 min y el worker procesa de a un material. Con CPU limitada, una cola de varios archivos grandes vencía antes de llegar a descargarlos. El archivo se baja al recibir el evento y se guarda en un staging temporal hasta indexarlo.
> 4. **ONNX limitado por hilos (nuevo):** en lugar de limitar todo el contenedor con `cpus: 1`, `LLM_ONNX_LOCAL_THREADS` acota solo el cómputo de embeddings.
> 5. **Contrato a v1.4.0 (2026-10-17):** se explicita el estado por tipo de origen sin cambiar canales, keys, envelope ni el enum de `failure_reason`. `FILE` queda declarado implementado y `LINK`/`VIDEO` **propuestos** (con `x-source-types`, `x-proposed-values` y `x-status`), aclarando que con `llm.rag.sources.link-enabled` / `video-enabled` en `false` (default) el consumidor los manda a `event_dead_letter`. El payload pasa a exigir, con `not` condicional, que LINK/VIDEO no lleven `object`, `content_hash`, `size_bytes`, `media_type` ni `file_name`; `url`/`transcript_url` suman `http`/`https` público, `maxLength: 2048` y no-logging; se documenta el mapeo de fallos de origen externo a los ocho códigos actuales. El AsyncAPI principal pasa a v9.7.0. Compatible hacia atrás para FILE.
> 6. **VIDEO restringido a YouTube (IMP-09, 2026-10-17):** el `url` de un VIDEO debe ser `youtube.com` (o subdominio) o `youtu.be`, con esquema `http`/`https`. Se agrega un `pattern` condicional al contrato (bilateral v1.4.0 y principal v9.7.0) y el `CourseMaterialListener` rechaza temprano cualquier otro host con `COURSE_MATERIAL_PUBLISHED con url de VIDEO fuera de YouTube`, en lugar de fallar recién en la extracción de captions.

---

## Tabla de contenido

1. [Objetivo](#1-objetivo)
2. [Definition of Done](#2-definition-of-done)
3. [Contexto y estado actual](#3-contexto-y-estado-actual)
4. [Decisiones y supuestos](#4-decisiones-y-supuestos)
5. [Cambios de contrato](#5-cambios-de-contrato)
6. [Diseño técnico por capa](#6-diseño-técnico-por-capa)
7. [Persistencia y migración](#7-persistencia-y-migración)
8. [Dependencias nuevas (WEBP)](#8-dependencias-nuevas-webp)
9. [Observabilidad](#9-observabilidad)
10. [Plan de tareas (WBS)](#10-plan-de-tareas-wbs)
11. [Estrategia de ramas](#11-estrategia-de-ramas)
12. [Plan de pruebas](#12-plan-de-pruebas)
13. [Documentación a actualizar](#13-documentación-a-actualizar)
14. [Gate de calidad](#14-gate-de-calidad)
15. [Riesgos y puntos abiertos](#15-riesgos-y-puntos-abiertos)
16. [Anexos](#16-anexos)

---

## 1. Objetivo

Alinear el contrato de ingesta de material con Tema 02 (Cursos) y el código de Tema 07 para que el
RAG indexe **todos los formatos que Cursos publica** por el mismo flujo (URL prefirmada + hash SHA-256):

- **Documentos:** PDF, Word (`.doc`/`.docx`), Excel (`.xls`/`.xlsx`), PowerPoint (`.ppt`/`.pptx`).
- **Texto:** CSV, TXT.
- **Imágenes:** PNG, JPG, WEBP (vía OCR).
- **Tope:** 20 MB para todos.

Además, dejar **definidas en el contrato** (marcadas como *propuestas*) las variantes `LINK` y `VIDEO`
que Cursos implementará luego, sin bloquear la entrega actual.

**Fuera de alcance:** `visibility` (es interno de Tema 07, ver §4), el retiro por `COURSE_ARCHIVED`
(ya implementado y gobernado aparte), y el pipeline de visión por computadora.

## 2. Definition of Done

- [ ] Contrato bilateral y contrato principal actualizados a **v1.3.0** (`media_type` enum + `source_type`); **v1.4.0** desde 2026-10-17 explicita el estado de LINK/VIDEO (ver corrección 5).
- [ ] El consumidor (`CourseMaterialListener`) y el worker aceptan los 12 MIME sin romper el caso PDF.
- [ ] Documentos ofimáticos, CSV y TXT se extraen e indexan.
- [ ] Imágenes PNG/JPG/WEBP se OCRizan e indexan; **imagen sin texto → no se procesa** (`FAILED`).
- [ ] `MaterialIngestionContractConformanceTest` lee el contrato y valida el **enum** (no queda el `const`).
- [ ] Cobertura ≥ **90 %** (`./mvnw verify` + `jacoco:report`) y gates Checkstyle/PMD en verde.
- [ ] Documentación de operación y estado actualizada.
- [ ] Sin `git push` (lo hace una persona).

## 3. Contexto y estado actual

- El motor ya **extrae ofimáticos** (`TikaDocumentExtractionAdapter.SUPPORTED_MEDIA_TYPES`) y hace **OCR de páginas de PDF** (`Tess4jOcrAdapter`), pero la ingesta por evento **solo admite `application/pdf`**.
- El contrato (`CourseMaterialPublishedEvent`) fija `media_type: const: application/pdf`.
- El worker (`RagIngestionJobWorker.extractFile`) exige firma `%PDF-` (`validatePdfSignature`).
- El listener (`CourseMaterialListener.rejectMetadata`) rechaza cualquier `media_type` distinto de PDF y **hardcodea `SourceType.FILE`**.
- `LINK`/`VIDEO` ya existen en el dominio (`SourceType`, migración `V59`, ramas del worker, `UrlExtractionPort`, `VideoTranscriptPort`) pero **no hay entrada de producción**.
- El endpoint multipart (`POST /api/llm/rag/documents`) ya acepta ofimáticos, pero **no está en el contrato con Cursos**.

Referencias de código (ubicaciones actuales):

| Artefacto | Rol | Punto de cambio |
|---|---|---|
| `CourseMaterialListener` | Consumidor de `courses.events` | `rejectMetadata`, `enqueue` (hardcode `SourceType.FILE`) |
| `RagIngestionJobWorker` | Worker de ingesta | `extract()` switch, `extractFile()`, `extractVideo()` |
| `DocumentUploadValidator` | Validación pre-descarga | `validatePdfMediaType`, `validatePdfSignature`, `hasValidSignature` |
| `TikaDocumentExtractionAdapter` | Extracción Tika | `SUPPORTED_MEDIA_TYPES` |
| `OcrPort` / `Tess4jOcrAdapter` | OCR | nuevo `recognizeImage` |
| `RagIngestionJobRepository` / `RagDocumentRepository` | Persistencia | columnas `source_type`/`url`/`transcript_url`/`media_type` (ya existen) |
| `MaterialIngestionContractConformanceTest` | Conformidad contrato↔código | `mediaTypeConstMatchesTheValidator` |

## 4. Decisiones y supuestos

| # | Decisión |
|---|---|
| D1 | `media_type` pasa de `const` a **enum de 12 MIME** (9 formatos, ofimáticos legacy + OOXML). |
| D2 | `source_type` (`FILE`/`LINK`/`VIDEO`) se agrega **opcional**, `default: FILE`. `LINK`/`VIDEO` **propuestos**. |
| D3 | Tope **20 MB** para todos los formatos (se respeta el contrato). |
| D4 | **CSV/TXT sin firma**: la integridad la da `content_hash` (SHA-256); no se valida por magic bytes. |
| D5 | **Imagen sin texto no se procesa**: OCR vacío → `FAILED` (gate de calidad), sin versión activa. |
| D6 | `visibility` **no va al contrato**: es interno de Tema 07, sin filtro de tutor por ahora y con origen sin definir. Se difiere a una tarea interna. |
| D7 | ~~El cambio de `media_type` no requiere migración~~ **Corregido:** `media_type` existe desde `V89` pero como `VARCHAR(64)`, y los MIME de Office no entran; `V141` lo agranda a `VARCHAR(255)`. `source_type`/`url`/`transcript_url` existen desde `V59` sin cambios. |
| D8 | Dependencia WEBP autorizada: `com.twelvemonkeys.imageio:imageio-webp`. |
| D9 | El OCR requiere Tesseract en la imagen y `LLM_RAG_OCR_ENABLED=true` (default `false`). |

## 5. Cambios de contrato

Se actualizan **dos** archivos (deben quedar consistentes):

1. `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` (bilateral; **lo lee el test de conformidad**): `1.2.0 → 1.3.0`; **v1.4.0** (2026-10-17) explicita LINK/VIDEO propuestos y las restricciones exclusivas de FILE.
2. `docs/contracts/llm-service.asyncapi.yaml` (principal): mismo `CourseMaterialPublishedEvent`; **v9.7.0** espeja la v1.4.0.

Cambios en `CourseMaterialPublishedEvent.payload`:

- `media_type`: `const: application/pdf` → **enum de 12 MIME** (§Anexo A).
- **`source_type`** nuevo (opcional, `default: FILE`): `FILE | LINK | VIDEO`.
- **`url`** (uri): para `LINK` (página) y `VIDEO` (video).
- **`transcript_url`** (uri, opcional): para `VIDEO`.
- **Requisitos condicionales** (`allOf` + `if/then`): `FILE` exige `object`, `content_hash`, `size_bytes`, `media_type`, `file_name`; `LINK`/`VIDEO` exigen `url`.
- **Sin cambios**: envelope, headers, `object`, `content_hash`, `size_bytes` (máx 20 971 520), `file_name`, `course_cohort_id`, `unit`, `topic`, `language`, `ownership`, `published_at`, y los eventos de resultado.

> **Compatibilidad:** un emisor que hoy manda `application/pdf` sigue cumpliendo (el enum lo incluye).
> `source_type` es opcional, así que el PDF de hoy valida aunque no se envíe. Bump de versión menor.

## 6. Diseño técnico por capa

### 6.1 Allowlist MIME compartida (dominio)

Nueva constante de dominio (sin Spring/Tika) que consuman el validador y el adaptador de Tika, para
que no diverjan. Ejemplo: `domain/rag/SupportedMediaTypes` con `Set<String>` y helpers
`isPdf(mediaType)`, `isText(mediaType)`, `isImage(mediaType)`.

```java
// domain/rag/SupportedMediaTypes.java
public final class SupportedMediaTypes {
  public static final Set<String> ALL = Set.of(
      "application/pdf",
      "application/msword",
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
      "application/vnd.ms-excel",
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
      "application/vnd.ms-powerpoint",
      "application/vnd.openxmlformats-officedocument.presentationml.presentation",
      "text/csv", "text/plain",
      "image/png", "image/jpeg", "image/webp");
  public static boolean isPdf(String m)   { return "application/pdf".equalsIgnoreCase(m); }
  public static boolean isText(String m)  { return "text/csv".equalsIgnoreCase(m) || "text/plain".equalsIgnoreCase(m); }
  public static boolean isImage(String m) { return m != null && m.startsWith("image/"); }
}
```

### 6.2 Listener (`CourseMaterialListener`)

- `rejectMetadata`: reemplazar la igualdad contra `application/pdf` por validación contra
  `SupportedMediaTypes.ALL` (mensaje: "media_type no soportado"). `UNSUPPORTED_MEDIA_TYPE`.
- Parsear `source_type` (opcional, default `FILE`) y validar el enum; si es `LINK`/`VIDEO`, exigir `url`
  (y `transcript_url` opcional para `VIDEO`). Construir `RagIngestionJob.Source` con el `SourceType`
  correcto y `url`/`transcript_url` (hoy hardcodea `SourceType.FILE`).
- Mantener el canonizado a minúsculas del `media_type`.

### 6.3 Worker (`RagIngestionJobWorker`)

- `extract()`: mantener el switch `FILE`/`LINK`/`VIDEO` (ya existe).
- `extractFile()`: `validatePdfMediaType` → `validateMediaType`; `validatePdfSignature` →
  `validateDocumentSignature`, **saltando la firma** para MIME de texto (`SupportedMediaTypes.isText`).
- Imágenes: rama nueva → OCR (§6.5).
- `DiagramSignalEnricher`: invocar **solo si es PDF** (`SupportedMediaTypes.isPdf`), sin depender de
  tragar excepciones de PDFBox sobre un no-PDF.

### 6.4 Validación (`DocumentUploadValidator`)

- `validatePdfMediaType(String)` → `validateMediaType(String)` contra `SupportedMediaTypes.ALL`
  (`UNSUPPORTED_MEDIA_TYPE`).
- `validatePdfSignature(byte[])` → `validateDocumentSignature(byte[])`: sumar firmas
  PNG (`89 50 4E 47`), JPEG (`FF D8 FF`) y WEBP (`RIFF....WEBP`) al `hasValidSignature` existente.
- Texto: **no** se valida por firma; la integridad la da el `content_hash` (ya verificado en `extractFile`).
- Conservar `PDF_MEDIA_TYPE` para compatibilidad/uso interno.

### 6.5 Extracción de documentos y texto

- `TikaDocumentExtractionAdapter.SUPPORTED_MEDIA_TYPES`: agregar `text/csv` y `text/plain`.
- Sin cambios en chunking ni indexado: el texto extraído sigue el pipeline normal.

### 6.6 Imágenes (OCR)

- `OcrPort`: nuevo método
  ```java
  Optional<String> recognizeImage(byte[] imageBytes, Duration budget);
  default Optional<String> recognizeImage(byte[] imageBytes) { return recognizeImage(imageBytes, null); }
  ```
- `Tess4jOcrAdapter`: implementar decodificando con `ImageIO.read(...)` → `BufferedImage` → `Tesseract`,
  reusando el `OCR_EXECUTOR`, el `budget` y el manejo de `LinkageError`/`Error` nativo existentes.
  Si `ImageIO.read` devuelve `null` → `Optional.empty()` (degradación predecible).
- Worker: para MIME de imagen → `ocr.recognizeImage(bytes, budget)` → `ExtractedPage(1, texto)`. Si el OCR
  devuelve vacío → **no se procesa** (reporta calidad `FAILED`, sin versión activa).

### 6.7 LINK/VIDEO (propuesto — cableado)

- Habilitar el parseo de `source_type` en el listener (§6.2). El motor de extracción ya existe
  (`UrlExtractionPort` para `LINK`, `CourseContentPort`/`VideoTranscriptPort` para `VIDEO`).
- **Marcar como propuesto**: no se entrega hasta que Cursos confirme `url`/`transcript_url`. Puede ir en
  una tarea/PR separado (ver §11).

### 6.8 Persistencia

- Columnas existentes: `source_type`, `url`, `transcript_url` (`V59`); `media_type`, `object_ref`,
  `content_hash`, `size_bytes`, `file_name` (`V89`). Verificar que `enqueue`/`mapRow` persistan/lean
  `source_type`, `url` y `transcript_url`. Ajustar si el listener deja de hardcodear `FILE`.

## 7. Persistencia y migración

- **`media_type` multiformato: con migración.** La columna existe (`V89`) pero mide `VARCHAR(64)`; `V141` la lleva a `VARCHAR(255)` (tope RFC 6838). Agrandar un `VARCHAR` no reescribe la tabla.
- **`source_type`/`url`/`transcript_url`: sin migración.** Existen desde `V59`.
- **`visibility`: fuera de este cambio** (tarea interna aparte). Si se implementa, reservará `V100`
  (columna en `rag_documents`, `default STUDENT`), pero **no** en esta rama.
- **Regla AGENTS.md §3:** cualquier DDL requiere instrucción explícita; la de `V141` la dio el dueño del cambio el 2026-10-15.

## 8. Dependencias nuevas (WEBP)

En `app/pom.xml` (solo el módulo `app`):

```xml
<dependency>
  <groupId>com.twelvemonkeys.imageio</groupId>
  <artifactId>imageio-webp</artifactId>
  <version>3.12.0</version> <!-- verificar última estable -->
</dependency>
```

- PNG/JPEG: nativos de `ImageIO` (sin dependencia).
- WEBP: TwelveMonkeys se auto-registra por SPI (`META-INF/services`); habilita `ImageIO.read(...)`.
- Transitivas: `imageio-core`, `common-lang`, `common-io`, `common-image`. Sin conflicto esperado con
  PDFBox/Tika.
- Verificación: `./mvnw -pl app dependency:tree -Dincludes=com.twelvemonkeys`.

## 9. Observabilidad

- Reusar las métricas existentes (`RagMetrics`): `recordPagesExtracted`, `recordChunksCreated`,
  `recordIngestionFailure(context, sourceType, reason)`, transiciones de estado.
- Las etiquetas de tipo ya contemplan `sourceType`; no se requieren nuevas series.
- Considerar una métrica/registro del **OCR vacío en imagen** (contabilizar como fallo de calidad),
  reusando `QUALITY_CHECK_FAILED`.
- **Sin cambios** en dashboards/alertas (no hay nuevo estado ni razón canónica).

## 10. Plan de tareas (WBS)

> Orden sugerido. Cada tarea es un commit/PR chico y testeable.

| ID | Tarea | Entregable | Depende de |
|---|---|---|---|
| T01 | Contrato: `media_type` enum + `source_type` (bilateral) | YAML v1.3.0 | — |
| T02 | Contrato: espejar en el AsyncAPI principal | YAML principal | T01 |
| T03 | Registrar cambio de contrato (changelog en `docs/registro/`) | Doc | T01, T02 |
| T04 | `SupportedMediaTypes` (allowlist compartida) | Clase dominio | — |
| T05 | `DocumentUploadValidator`: `validateMediaType` + `validateDocumentSignature` | Código + tests | T04 |
| T06 | `TikaDocumentExtractionAdapter`: `+ text/csv`, `+ text/plain` | Código + tests | T04 |
| T07 | `CourseMaterialListener`: allowlist en `rejectMetadata` | Código + tests | T04 |
| T08 | `RagIngestionJobWorker.extractFile`: validador nuevo + skip firma texto + diagramas solo PDF | Código + tests | T05, T06 |
| T09 | Dependencia WEBP en `app/pom.xml` | `pom.xml` | — |
| T10 | `OcrPort.recognizeImage` + `Tess4jOcrAdapter` | Código + tests | T09 |
| T11 | Worker: rama de imagen → OCR; vacío → no procesa | Código + tests | T10 |
| T12 | Conformidad: `MaterialIngestionContractConformanceTest` contra el enum | Test | T01 |
| T13 | IT: E2E PPTX y PNG por evento (Testcontainers) | Tests | T08, T11 |
| T14 | Docs: operación, estado (ep-09), spike, adenda | Docs | todo |
| T15 | *(Opcional, propuesto)* Listener: parseo y cableado de `source_type` LINK/VIDEO | Código + tests | T07 |
| T16 | Migración `V141`: `media_type` a `VARCHAR(255)` | SQL + IT | — |
| T17 | Dead-letter de errores de base en `courses.events` | Código + tests | — |
| T18 | Descarga al recibir + staging temporal | Código + tests | T07 |
| T19 | `LLM_ONNX_LOCAL_THREADS` y configuración del server (`compose.server.yaml`) | Código + config | — |

**Secuencia por PR (recomendada):**

1. PR-1 `Contrato + allowlist + validación`: T01, T02, T03, T04, T05, T12 (sin cambio de comportamiento de extracción salvo aceptar tipos).
2. PR-2 `Documentos y texto`: T06, T07, T08, T13 (parte documentos/texto).
3. PR-3 `Imágenes OCR`: T09, T10, T11, T13 (parte imágenes).
4. PR-4 `Docs`: T14.
5. (Futuro) PR-5 `LINK/VIDEO`: T15, cuando Cursos confirme campos.

## 11. Estrategia de ramas

Convención (`AGENTS.md` §6.A): `fix/<desc>` o `feature/<desc>` → PR contra **`develop`**; `release/*`/`hotfix/*` → `main`.

**Propuesta:**

- **Rama paraguas (esta):** `fix/ep09-ampliar-contrato-rag` (base `origin/develop`) — contiene el
  contrato v1.4.0 y este spec.
- **Opción A (recomendada) — una sola rama:** desarrollar todo en `fix/ep09-ampliar-contrato-rag`.
  Simple; adecuado porque el cambio es acotado (no hay migración). PR único contra `develop`.
- **Opción B — rama paraguas + sub-ramas por PR:**
  - `fix/ep09-contrato-material-multiformato` → PR-1.
  - `feature/ep09-ingesta-documentos-texto` → PR-2.
  - `feature/ep09-ingesta-imagenes-ocr` → PR-3 (incluye dependencia WEBP, que exige revisión aparte).
  - `feature/ep09-ingesta-link-video` → PR-5 (futuro, no mergear hasta confirmar con Cursos).
  - Cada sub-rama sale de `develop` y se mergea por PR; `fix/ep09-ampliar-contrato-rag` puede quedar
    como la rama de documentación/contrato (PR-1 + PR-4).

**Recomendación:** **Opción A** si se entrega en una sola pasada; **Opción B** si la dependencia WEBP o el
OCR de imágenes demoran la parte de documentos/texto (separar reduce riesgo de bloqueo).

> **Sin push:** el agente deja los commits locales; el push y el PR los hace una persona.

## 12. Plan de pruebas

### 12.1 Unitarias

- **`DocumentUploadValidatorTest`**: acepta cada MIME de la allowlist; rechaza `image/gif`, `application/zip`,
  `application/octet-stream` con `UNSUPPORTED_MEDIA_TYPE`; acepta firmas PNG/JPEG/WEBP; texto sin firma no
  se rechaza por firma (regla explícita).
- **`TikaDocumentExtractionAdapterTest`**: extrae CSV y TXT mínimos.
- **`CourseMaterialListenerTest`**: cada `media_type` se encola; tipo fuera de allowlist → dead-letter;
  parseo de `source_type` (default `FILE`); `url` requerido para `LINK`/`VIDEO`.
- **`RagIngestionJobWorkerTest`**: DOCX/PPTX se procesan (invertir el negativo actual); CSV/TXT sin firma;
  imagen → OCR → indexado; imagen con OCR vacío → no procesa; no-PDF no dispara diagramas.
- **`MaterialIngestionContractConformanceTest`**: `media_type` es enum y coincide con `SupportedMediaTypes.ALL`.
- **OCR**: `Tess4jOcrAdapterTest` (imagen PNG/JPG/WEBP → texto; fallback si no hay reader).

### 12.2 Integración (Testcontainers: Postgres + Kafka + Garage)

- **`RagMultiFormatIngestionIT`**: `COURSE_MATERIAL_PUBLISHED` con `.pptx` real → `MATERIAL_INDEXED`.
- **`RagImageOcrIngestionIT`**: `.png` con texto → OCR → `MATERIAL_INDEXED`.
- **`RagImageWithoutTextIT`**: `.png` sin texto → `MATERIAL_INDEXING_FAILED` (`QUALITY_CHECK_FAILED`).
- **`RagIngestionJobRepositoryIT`**: un job con el MIME de `.pptx` (73 caracteres) se persiste y se lee igual (`V141`).

### 12.3 E2E / smoke (servicios reales)

- Flujo Tema 02 → Kafka → worker → índice por cada familia (documento, texto, imagen), con
  `traceparent`/`X-Request-Id` propagados.
- Errores: `UNSUPPORTED_MEDIA_TYPE`, `HASH_MISMATCH`, `SIZE_LIMIT_EXCEEDED`, dead-letter.

### 12.4 Conformidad del contrato (documentación ejecutable)

```bash
./mvnw -pl app test -Dtest=MaterialIngestionContractConformanceTest
```

Si el contrato y el código divergen, el CI falla. Ver [Anexo C](#anexo-c-guía-de-testeo-de-la-documentación).

## 13. Documentación a actualizar

| Documento | Cambio |
|---|---|
| `docs/03-.../rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md` | Formatos soportados; OCR de imágenes; troubleshooting |
| `docs/03-.../rag-e-ingesta/04-spike-automatizacion-rag-deterministico.md` | §12.6/§12.7 (contrato ampliado) |
| `docs/06-.../ep-09/ingesta.md` y `README.md` | El evento admite documentos, texto e imágenes |
| `docs/contracts/equipos/tema-02-adenda-ingesta-rag-borrador.md` | Punterizar los puntos cerrados; `visibility` fuera |
| `docs/07-.../tareas/ep-09/h05.md` | Actualizar afirmaciones de "solo PDF" |
| `docs/registro/<fecha>-contrato-ingesta-material-multiformato.md` | Changelog del contrato (nuevo) |

## 14. Gate de calidad

Antes de abrir el PR (`AGENTS.md` §6.D):

```bash
git diff --check
test -f .code_quality/checkstyle_rules.xml && test -f .code_quality/pmd_rules.xml
rg -n "maven-checkstyle-plugin|maven-pmd-plugin" pom.xml
./mvnw clean compile
./mvnw verify
./mvnw jacoco:report
```

- Cobertura **≥ 90 %** (obligatorio); `domain.rag` con mínimo por paquete.
- Prueba focalizada de cada cambio (validator/listener/worker/conformidad/OCR) y E2E por formato.
- No modificar reglas de Checkstyle/PMD ni el umbral.

## 15. Riesgos y puntos abiertos

1. **Cursos aún no emite LINK/VIDEO**: el contrato los marca *propuestos*; no bloquear la entrega de documentos/texto/imágenes.
2. **OCR operativo**: sin `LLM_RAG_OCR_ENABLED=true` y Tesseract, las imágenes no se indexan (aceptado y documentado).
3. **WEBP**: verificar el reader en el contenedor antes de cerrar (probar con un WEBP real).
4. **Texto sin firma**: mitigado por `content_hash` + detección de Tika; conviene un test que verifique que un binario arbitrario no se trate como CSV/TXT.
5. **Nombres de campos LINK/VIDEO**: a confirmar con Tema 02.
6. **`visibility`**: al ser interno, no debe filtrarse al contrato; riesgo de reabrir la discusión en la issue.
7. **Numeración Flyway**: `V141` (develop llega a `V140`); `visibility`, si se hace, toma el siguiente libre.

## 16. Anexos

### Anexo A — Allowlist MIME

| Formato | MIME |
|---|---|
| PDF | `application/pdf` |
| Word | `application/msword`, `application/vnd.openxmlformats-officedocument.wordprocessingml.document` |
| Excel | `application/vnd.ms-excel`, `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` |
| PowerPoint | `application/vnd.ms-powerpoint`, `application/vnd.openxmlformats-officedocument.presentationml.presentation` |
| CSV | `text/csv` |
| TXT | `text/plain` |
| PNG | `image/png` |
| JPG | `image/jpeg` |
| WEBP | `image/webp` |

### Anexo B — `CourseMaterialPublishedEvent.payload` (resumen)

| Campo | Tipo | Oblig. | Uso |
|---|---|---|---|
| `material_id` | uuid | Sí | Identidad + idempotencia |
| `version` | integer ≥ 1 | Sí | Versionado (mayor reemplaza) |
| `source_type` | `FILE\|LINK\|VIDEO` | No (default `FILE`) | Discrimina el tipo |
| `object` | `MaterialObject` | Cond. FILE | `object_ref = bucket/key` |
| `content_hash` | `ContentHash` (SHA-256) | Cond. FILE | Integridad |
| `size_bytes` | integer 1..20971520 | Cond. FILE | Tope 20 MB |
| `media_type` | enum (12 MIME) | Cond. FILE | Tipo declarado |
| `file_name` | string | Cond. FILE | Cita |
| `url` | uri | Cond. LINK/VIDEO | Fuente externa / video |
| `transcript_url` | uri | No (VIDEO) | Transcripción de Cursos |
| `course_cohort_id` | uuid | Sí | Partición |
| `unit` / `topic` | string | No | Cobertura |
| `language` | ISO 639-1 | No (default `es`) | Idioma |
| `ownership` | `Ownership` | Sí | Auditoría |
| `published_at` | date-time | Sí | Auditoría |

**Requisitos condicionales:** `FILE` → `object`,`content_hash`,`size_bytes`,`media_type`,`file_name`;
`LINK` → `url`; `VIDEO` → `url`.

### Anexo C — Guía de testeo de la documentación

1. `MaterialIngestionContractConformanceTest` (lee el YAML bilateral y lo compara con el código).
2. `npx @asyncapi/cli validate <archivo>` si se incorpora la herramienta.
3. Coherencia entre el contrato bilateral y el principal (enum, `source_type`, tope, `event_type`, required).
4. Verificador de enlaces de `docs/00-.../09-deteccion-de-repeticiones.md`.
5. Revisión narrativa de §13.
