# SDD 11 — Reemplazo Atómico de Materiales, Versión Monotónica y Diagnósticos Granulares de Ingesta RAG

> **Tipo de documento:** Specification-Driven Development (SDD) — especificación, arquitectura y plan de implementación.  
> **Objeto:** Resolver integralmente la resiliencia en el ciclo de vida de materiales en `llm-service`: soporte de reemplazo atómico sin tiempo de indisponibilidad (*Shadow Indexing* / *Zero-Downtime*), descarte seguro de eventos desordenados mediante versión monotónica, y enriquecimiento del evento `MATERIAL_INDEXING_FAILED` con sub-códigos de diagnóstico precisos para el docente en Cursos.  
> **Rama de trabajo propuesta:** `feature/rag-atomic-replacement-and-diagnostics`  
> **Fecha:** 2026-11-04.  
> **Estado:** **Propuesto** (documento de diseño para revisión del equipo).  
> **Regla de oro:** Este documento **no ejecuta** DDL ni crea migraciones Flyway sin aprobación directa; las propone formalmente en el gate G0 si fueran necesarias.

---

## Índice

1. [Punto de partida y problemática](#1-punto-de-partida-y-problemática)
   - 1.1. Hechos verificados en el código y producción
   - 1.2. Restricciones duras de diseño
   - 1.3. Gate G0: acuerdos previos con Tema 02 (Cursos)
2. [Alcance funcional y criterios de aceptación](#2-alcance-funcional-y-criterios-de-aceptación)
3. [Arquitectura de la solución](#3-arquitectura-de-la-solución)
   - 3.1. Diagnósticos granulares en `MATERIAL_INDEXING_FAILED`
   - 3.2. Ciclo de vida con *Shadow Indexing* (Reemplazo Atómico)
   - 3.3. Ordenamiento causal estricto por `material_version`
   - 3.4. Deduplicación e idempotencia tras fallos
4. [Plan de implementación SDD](#4-plan-de-implementación-sdd)
   - 4.1. Unidades de trabajo (Work Units)
   - 4.2. Grafo de Dependencias (DAG)
5. [Casos Borde y Comportamiento Defensivo](#5-casos-borde-y-comportamiento-defensivo)
   - 5.1. Resubida inmediata mientras la versión previa está en proceso
   - 5.2. Resubida de archivo idéntico (Colisión de hash / Zero-diff)
   - 5.3. Eliminación del material mientras se vectoriza la nueva versión
   - 5.4. Resubida sobre un material que estaba en DEAD_LETTER
   - 5.5. Caída o reinicio del worker a mitad del chunking (Limpieza de Staging)
   - 5.6. Desactivación de IA en la cohorte durante la ingesta
   - 5.7. Cambio de tipo de origen sobre el mismo identificador
   - 5.8. Política de purga y recolección de basura (Garbage Collection)
6. [Taxonomía de Materiales y Casos Específicos por Tipo de Fuente](#6-taxonomía-de-materiales-y-casos-específicos-por-tipo-de-fuente)
   - 6.1. Presentaciones y Diapositivas (PPTX, PPT, ODP)
   - 6.2. Planillas y Datos Tabulares (CSV, XLSX, XLS)
   - 6.3. Documentos Ofimáticos Ricos (DOCX, ODT, RTF)
   - 6.4. Archivos de Código y Repositorios (GITHUB_REPO)
   - 6.5. Páginas y Enlaces Web (LINK)
   - 6.6. Videos y Contenido Audiovisual (VIDEO)
   - 6.7. Imágenes y Diagramas (PNG, JPG, WEBP)
   - 6.8. Secciones Editoriales (SECTION / HTML y Markdown)
7. [Trazabilidad AC ↔ Unidades ↔ Pruebas](#7-trazabilidad-ac--unidades--pruebas)
8. [Gates de Calidad](#8-gates-de-calidad)

---

## 1. Punto de partida y problemática

### 1.1. Hechos verificados en el código y producción

1. **Códigos de error tipo "paraguas":** En [`RagJobFailureClassifier.java`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/worker/RagJobFailureClassifier.java), el RAG emite códigos agregados como `INVALID_SOURCE`. Esto engloba indistintamente un PDF cifrado con contraseña ([`EncryptedDocumentException`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/infrastructure/rag/TikaDocumentExtractionAdapter.java)), un archivo dañado o un tipo MIME incompatible. Cursos no puede dar feedback natural al docente con ese único código.
2. **Indisponibilidad durante la resubida (*Downtime*):** Si un docente resube un archivo o Cursos envía `COURSE_MATERIAL_RETIRED` seguido de `COURSE_MATERIAL_PUBLISHED`, los chunks previos se desactivan o eliminan inmediatamente. Durante los minutos que tarda la vectorización de la nueva versión, el tutor con IA carece de contexto de esa unidad. Si la nueva versión falla, la unidad queda con 0 chunks.
3. **Eventos desordenados en Kafka:** Ante reintentos del broker o consumo concurrente, un evento `COURSE_MATERIAL_RETIRED` de una versión antigua puede llegar después de una publicación de versión más nueva, eliminando erróneamente el material activo (`rag-estabilizacion-handoff.md`).
4. **Almacenamiento de estado en Cursos:** Se verificó que Cursos ya posee las columnas `indexing_status` y `indexing_failure_reason` en `course_content`, listas para almacenar diagnósticos si `llm-service` los provee de forma comprensible.

### 1.2. Restricciones duras de diseño

- **Arquitectura Hexagonal pura:** Cero acoplamiento a frameworks en `domain/rag`.
- **Compatibilidad hacia atrás (Backward Compatibility):** El payload de `llm.events` debe ser retrocompatible con consumidores existentes de `MATERIAL_INDEXING_FAILED`.
- **Inmutabilidad y Java 21:** Todos los DTOs, eventos y comandos deben ser `record`.
- **Quality Gates inviolables:** Cobertura mínima de 90%, Checkstyle y PMD sin supresiones ad-hoc.
- **Sin DDL destructivo:** No alterar tablas ni estructuras vigentes sin migración aditiva.

### 1.3. Gate G0: acuerdos previos con Tema 02 (Cursos)

* Aprobación del enriquecimiento del payload en `llm.events` (AsyncAPI v1.x) con `sub_reason` y `human_hint`.
* Confirmación de que Cursos persiste y refleja el motivo en la UI docente.

---

## 2. Alcance funcional y criterios de aceptación

* **AC1 — Diagnósticos Granulares:** Al fallar una ingesta, el evento `MATERIAL_INDEXING_FAILED` debe contener un código específico distinguible:
  * `DOCUMENT_PASSWORD_PROTECTED`: PDF/Office cifrado con clave.
  * `TRANSCRIPT_UNAVAILABLE`: Video de YouTube sin subtítulos disponibles.
  * `IMAGE_WITHOUT_TEXT`: Imagen o escaneo sin caracteres extraíbles (`QUALITY_BELOW_THRESHOLD`).
  * `SOURCE_UNREACHABLE`: Enlace externo 404 o timeout.
  * `SOURCE_ACCESS_DENIED`: Enlace externo 401/403.
* **AC2 — Reemplazo Atómico (*Shadow Indexing*):** Si se publica una versión `N+1` de un material que ya tiene una versión `N` indexada:
  * Los chunks de la versión `N` continúan activos y sirviendo consultas al Tutor y al Agente.
  * La versión `N+1` se descarga, extrae y vectoriza en segundo plano.
  * Solo al alcanzar el estado `SUCCEEDED`, en una transacción atómica se activan los chunks de `N+1` y se retiran los de `N`.
  * Si `N+1` fracasa, la versión `N` permanece intacta y activa.
* **AC3 — Control Monotónico Causal:** Todo evento `COURSE_MATERIAL_RETIRED` o `COURSE_MATERIAL_PUBLISHED` con `material_version <= version_activa` debe ser descartado de forma segura e idempotente sin alterar el estado actual.
* **AC4 — Recuperabilidad desde `DEAD_LETTER`:** Un material en `DEAD_LETTER` no debe bloquear la ingesta de una nueva versión o de una corrección enviada con el mismo `content_id`.
* **AC5 — Heurísticas Defensivas por Tipo de Fuente:** El pipeline de extracción y chunking debe aplicar las reglas especializadas por tipo de material (slide chunking sin notas de orador en PPTX, cabeceras repetidas en tablas/CSV, descarte de archivos minificados en repositorios, y detección de SPAs vacías en enlaces web).

---

## 3. Arquitectura de la solución

```
+---------------------------------------------------------------------------------+
|                               llm-service (Tema 07)                             |
|                                                                                 |
|  [Kafka: courses.events]                                                        |
|         │                                                                       |
|         ▼                                                                       |
|  CourseMaterialConsumer                                                         |
|         │                                                                       |
|         ▼ (Verifica material_version > active_version)                          |
|  RagMaterialVersionGuard ──[Descarta si versión obsoleta]                       |
|         │                                                                       |
|         ▼ (Encola job)                                                          |
|  rag_ingestion_jobs (PostgreSQL)                                                |
|         │                                                                       |
|         ▼ (Worker asíncrono)                                                    |
|  RagIngestionJobWorker                                                          |
|         ├──────────────────────────────┬─────────────────────────────────────┐  |
|         ▼ (Extracción & Vectorizado)   ▼ (Fallo permanente)                  │  |
|   Shadow Indexing                  RagJobFailureClassifier                   │  |
|   Chunks con version=N+1            Categoriza causa granular                │  |
|         │                                      │                             │  |
|         ▼                                      ▼                             │  |
|   Transacción Atómica:             EventOutbox (Kafka: llm.events)           │  |
|   - Activa version N+1              MATERIAL_INDEXING_FAILED                 │  |
|   - Retira version N                payload: { reason, sub_reason, hint }   │  |
+---------│--------------------------------------│-----------------------------│--+
          │ (pgvector listo)                     │ (Notificación)              │
          ▼                                      ▼                             │
    Tutor / Agente                  Tema 02 (Cursos UI)                        │
   (Cero Downtime)              Muestra badge ⚠️ y texto humano                 │
```

### 3.1. Diagnósticos Granulares en Eventos

Se extiende el enum de dominio [`RagFailureReason`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/rag/RagFailureReason.java) para contemplar sub-razones cerradas:

```java
public record MaterialFailureDiagnostic(
    String reason,      // "INVALID_SOURCE", "TRANSCRIPT_UNAVAILABLE", etc. (retrocompatible)
    String subReason,   // "DOCUMENT_PASSWORD_PROTECTED", "IMAGE_WITHOUT_TEXT", etc.
    String humanHint    // "El archivo requiere contraseña. Subí una copia sin cifrar."
) {}
```

El mapper hacia el evento outbox incluye estos campos en el JSON emitido a Kafka, permitiendo a Cursos mapearlos directamente a su campo `indexing_failure_reason`.

### 3.2. Ciclo de Vida con *Shadow Indexing*

Para evitar vaciar el contexto de la cohorte durante actualizaciones:
1. `rag_documents` y `rag_document_chunks` registran `material_version`.
2. Una columna booleana `is_active` determina si el chunk es visible para el retriever del tutor (`similarity_search`).
3. Los chunks de la nueva versión se insertan con `is_active = false`.
4. Al completarse exitosamente la vectorización:
   ```sql
   BEGIN;
   UPDATE llm.rag_document_chunks SET is_active = false WHERE material_id = :id AND material_version < :newVersion;
   UPDATE llm.rag_document_chunks SET is_active = true WHERE material_id = :id AND material_version = :newVersion;
   UPDATE llm.rag_documents SET is_active = true, version = :newVersion WHERE material_id = :id;
   COMMIT;
   ```

### 3.3. Ordenamiento Causal por `material_version`

En el adaptador de entrada de Kafka:
```java
if (incomingVersion <= currentActiveVersion) {
    LOG.warn("Descartando evento desordenado para material {} versión {} (versión activa: {})",
        materialId, incomingVersion, currentActiveVersion);
    return;
}
```

---

## 4. Plan de implementación SDD

### 4.1. Unidades de Trabajo (Work Units)

* **WU-1: Tipificación Granular de Fallos en Dominio y Clasificador**
  * Extender [`RagErrorClassifier`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/rag/RagErrorClassifier.java) y [`RagJobFailureClassifier`](file:///home/lara/orca/workspaces/tpi-llm/feature-rag-sections/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/worker/RagJobFailureClassifier.java) para propagar `MaterialFailureDiagnostic`.
  * Pruebas unitarias completas en `RagJobFailureClassifierTest`.
* **WU-2: Enriquecimiento del Evento Outbox `MATERIAL_INDEXING_FAILED`**
  * Actualizar el record del evento Kafka en `adapter/out/messaging` y su serializador JSON.
  * Verificar compatibilidad con los fixtures existentes en `RagMaterialResultEventsIT`.
* **WU-3: Guardián de Versión Monotónica y Retiro Seguro**
  * Implementar `RagMaterialVersionGuard` en la capa de aplicación.
  * Filtrar eventos de retiro y publicación tardíos en `CourseMaterialConsumer`.
* **WU-4: Shadow Indexing y Swap Atómico en Worker de Ingesta**
  * Modificar `RagIngestionJobWorker` para vectorizar en modo *staging* y activar en transacción atómica al completar.
  * Pruebas de integración en `RagIngestionRetryFlowIT`.
* **WU-5: Heurísticas Defensivas y Parsers Especializados por Tipo de Fuente**
  * Configurar Apache Tika en `TikaDocumentExtractionAdapter` para omitir notas de orador en PPTX y control de cambios en DOCX.
  * Implementar chunking tabular con encabezados en CSV y tablas.
  * Incorporar detector de líneas minificadas (>2.000 chars) en `GitHubRepositoryExtractor`.
  * Detectar DOMs vacíos de SPAs en `UrlExtractionPort`.
  * Pruebas unitarias en `TikaDocumentExtractionAdapterTest`, `VideoTranscriptExtractionAdapterTest` y `GitHubRepositoryExtractorTest`.

### 4.2. Grafo de Dependencias (DAG)

```mermaid
flowchart TD
    WU1["WU-1: Tipificación Granular"] --> WU2["WU-2: Evento Outbox Enriquecido"]
    WU3["WU-3: Guardián de Versión Monotónica"] --> WU4["WU-4: Shadow Indexing y Swap Atómico"]
    WU5["WU-5: Heurísticas Defensivas por Tipo"] --> WU4
    WU2 --> WU4
```

---

## 5. Casos Borde y Comportamiento Defensivo

El diseño contempla y mitiga de forma explícita los 8 escenarios de borde más críticos en entornos distribuidos:

### 5.1. Resubida rápida mientras la versión previa está procesándose (Thrashing)
* **Escenario:** El docente sube la v1 (documento de 50 páginas). A los 10 segundos, se da cuenta de un error y sube la v2 mientras el job de v1 sigue en estado `RUNNING` generando embeddings.
* **Comportamiento defensivo:**
  1. Al encolarse la v2, el sistema marca el job de v1 en la tabla `rag_ingestion_jobs` como `SUPERSEDED` (cancelado/superado).
  2. En cada ciclo del worker de embeddings (antes de invocar el modelo ONNX por lote), se verifica si el trabajo fue marcado como `SUPERSEDED`.
  3. Si fue cancelado, aborta la computación de inmediato, liberando CPU/memoria y evitando que v1 intente hacer un swap atómico sobre v2.

### 5.2. Resubida de archivo idéntico (Colisión de SHA-256 / Zero-diff)
* **Escenario:** El docente reenvía o resube el mismo archivo exactamente igual (mismo SHA-256) pensando que no subió.
* **Comportamiento defensivo:**
  * **Atajo de deduplicación:** El worker calcula el SHA-256 del contenido descargado. Si ya existe un documento en `rag_documents` con el mismo hash y estado `SUCCEEDED`, **no re-chunkéa ni recalcula embeddings**.
  * Simplemente actualiza el puntero de `material_version` al nuevo valor y confirma el job como `SUCCEEDED` en milisegundos, ahorrando cómputo y cuota.

### 5.3. Eliminación del material mientras se vectoriza la nueva versión
* **Escenario:** Mientras v2 está en `RUNNING` calculando vectores, el docente decide borrar el material por completo desde Cursos (`COURSE_MATERIAL_RETIRED`).
* **Riesgo:** Si el worker finaliza después de que el evento de retiro se procesó, podría "resucitar" el material dejando chunks activos de un archivo borrado.
* **Comportamiento defensivo:**
  * Inmediatamente antes de ejecutar el `COMMIT` del swap atómico, la transacción verifica si el material fue marcado como `RETIRED` en `rag_documents`.
  * Si fue retirado, se hace `ROLLBACK`, se descartan los chunks de staging y se marca el job como `ABORTED_BY_RETIREMENT`.

### 5.4. Resubida sobre un material que estaba en DEAD_LETTER
* **Escenario:** La v1 falló porque tenía contraseña (`INVALID_SOURCE` -> `DEAD_LETTER`). El docente resube la v2 sin contraseña.
* **Comportamiento defensivo:**
  * La fila previa en `DEAD_LETTER` no tiene chunks activos (`is_active = true`).
  * Las restricciones de unicidad en la base de datos están indexadas por `(course_cohort_id, content_id, material_version)` o con predicados parciales `WHERE state IN ('QUEUED', 'RUNNING')`, permitiendo que la v2 entre a la cola sin colisionar con el registro histórico de fallo.
  * Al completarse v2, se activa como la primera versión funcional.

### 5.5. Caída o reinicio del worker a mitad del chunking (Limpieza de Staging)
* **Escenario:** El contenedor o pod de `llm-service` se reinicia (SIGTERM / OOM) cuando se habían insertado 150 de 300 chunks de la nueva versión.
* **Comportamiento defensivo:**
  * Dado que todos los chunks de la nueva versión se insertan con `is_active = false`, los fragmentos a medio escribir son **completamente invisibles** para el tutor y nunca contaminan las búsquedas semánticas.
  * Al reiniciarse el job tras expirar el lock de worker huérfano (umbral de 15 min), el worker ejecuta un paso previo idempotente:
    ```sql
    DELETE FROM llm.rag_document_chunks 
    WHERE material_id = :id AND material_version = :version AND is_active = false;
    ```
  * Luego recomienza la inserción limpia desde cero.

### 5.6. Cohorte con o sin IA (Indexación universal independiente del modo IA)
* **Escenario:** El curso tiene la IA desactivada (`ai_enabled = false`), o el docente apaga el switch de IA de la cohorte mientras se está procesando un material.
* **Principio arquitectónico:** Según la especificación del sistema (`04-spike-automatizacion-de-rag.md` y HU-A `LLM-EP09-H10`), **el material se indexa SIEMPRE, haya IA o no en la cohorte**.
* **Comportamiento defensivo:**
  1. El pipeline de ingesta, chunking e indexado no se frena ni se difiere por el estado del switch de IA.
  2. Los chunks se indexan tanto en el motor léxico determinístico de PostgreSQL (`tsvector` + GIN) como en la base vectorial con el modelo local de embeddings (`onnx-local`, costo marginal $0).
  3. El flag `ai_enabled` solo condiciona la **fase de consulta/recuperación en tiempo de ejecución** (si el Tutor/Agente responde con síntesis generativa LLM o con recuperación léxica determinística extractiva por plantilla), garantizando que el material esté 100% disponible inmediatamente si la cohorte activa la IA más adelante.

### 5.7. Cambio de tipo de origen sobre el mismo identificador
* **Escenario:** El docente tenía un `LINK` a un documento web y decide reemplazarlo por un archivo `FILE` (PDF) o un repositorio `GITHUB_REPO` manteniendo el mismo `content_id`.
* **Comportamiento defensivo:**
  * Dado que los extractores (`TikaDocumentExtractionAdapter` vs `UrlExtractionPort` vs `GitHubRepositoryExtractor`) producen metadatos de chunk diferentes (número de página vs URL de ancla vs ruta de archivo), el swap atómico no intenta "actualizar" chunks existentes: elimina los inactivos previos y monta el árbol completo de chunks correspondiente al nuevo `source_type`.

### 5.8. Política de purga y recolección de basura (Garbage Collection)
* **Escenario:** Un material se actualiza 15 veces a lo largo del semestre escolar. `rag_document_chunks` acumula miles de vectores viejos con `is_active = false`, aumentando innecesariamente el tamaño del índice HNSW/IVFFlat en `pgvector`.
* **Comportamiento defensivo:**
  * **Retención N-1:** Al activarse la versión `N`, la transacción conserva la versión inmediata anterior `N-1` para auditoría y borra definitivamente cualquier chunk con `version <= N-2`:
    ```sql
    DELETE FROM llm.rag_document_chunks 
    WHERE material_id = :id AND material_version <= (:newVersion - 2);
    ```

---

## 6. Taxonomía de Materiales y Casos Específicos por Tipo de Fuente

A continuación se detalla la matriz de tratamiento y casos de borde según la naturaleza del material subido:

### 6.1. Presentaciones y Diapositivas (`PPTX`, `PPT`, `ODP`)
* **Estrategia de chunking:** Chunking por diapositiva (*Slide-level chunking*). Cada chunk se prefija con el metadato: `[Diapositiva N: Título de la diapositiva]`.
* **Caso borde 1 (Slides puramente visuales / capturas de código):** Presentaciones con solo 3 palabras por diapositiva e imágenes incrustadas. Si la extracción no alcanza el umbral mínimo de tokens útiles (50 tokens), se rechaza con `PPT_SLIDES_LOW_TEXT` (*"La presentación contiene muy poco texto legible. Si incluye imágenes de código o diagramas, la IA no puede leerlos sin transcripción textual"*).
* **Caso borde 2 (Notas del orador / Speaker notes):** Las notas privadas del docente pueden contener soluciones a preguntas o apuntes pedagógicos internos. Tika se configura para **ignorar `speaker-notes`** y extraer estrictamente el contenido visible proyectado a los alumnos.

### 6.2. Planillas y Datos Tabulares (`CSV`, `XLSX`, `XLS`)
* **Estrategia de chunking:** Chunking tabular contextualizado. Si una tabla tiene 500 filas, no se puede partir en texto plano ciego, porque la fila 400 perdería el nombre de las columnas. Cada chunk replica la fila de encabezados: `[Columnas: ID | Concepto | Definición]`.
* **Caso borde 1 (Planillas de cálculo sin valores calculados):** Archivos Excel con fórmulas sin evaluar o errores de celda (`#REF!`, `#DIV/0!`, `#VALUE!`). Se extrae el valor en caché calculado por el último guardado (`cached-formula-values`). Si no hay valores evaluados, se emite `SPREADSHEET_UNRESOLVED_FORMULAS`.
* **Caso borde 2 (Planillas de datos numéricos masivos):** Tablas de miles de filas con solo números (matrices numéricas) que carecen de densidad semántica. Se rechaza con `TABULAR_DATA_NO_TEXT` para evitar saturar la base vectorial con vectores vacíos de significado.

### 6.3. Documentos Ofimáticos Ricos (`DOCX`, `ODT`, `RTF`)
* **Estrategia de chunking:** Segmentación jerárquica por títulos (`Heading 1`, `Heading 2`).
* **Caso borde 1 (Control de cambios / Track Changes activado):** Si el docente sube un archivo con revisiones abiertas, pueden coexistir fragmentos tachados y comentarios al margen. Tika se parametriza con `setIncludeDeletedContent(false)` e ignora comentarios editoriales (`w:comment`).
* **Caso borde 2 (Protección contra escritura vs. Protección de lectura):** Muchos PDFs y Word están protegidos contra edición de copiado, pero son perfectamente legibles sin contraseña de apertura. El clasificador distingue `ReadProtection` (falla) de `WriteProtection` (se extrae normalmente).

### 6.4. Archivos de Código y Repositorios (`GITHUB_REPO`)
* **Estrategia de chunking:** Chunking delimitado por funciones, clases o bloques de código, con encabezado de ruta relativa: `[Archivo: src/main/Service.java]`.
* **Caso borde 1 (Archivos minificados / Bundles compilados):** Archivos como `.min.js` o bundles de 2 MB en una sola línea de 80.000 caracteres rompen el tokenizador y bloquean la memoria de inferencia. Regla defensiva: si una línea excede los 2.000 caracteres sin saltos de línea, el archivo se descarta con `CODE_FILE_MINIFIED`.
* **Caso borde 2 (Carpetas de dependencias y binarios en el repo):** Repositorios que incluyen accidentalmente `node_modules/`, `target/`, `.git/`, `.class` o `.jar`. El extractor de repositorio aplica la lista de exclusión obligatoria ignorando directorios no pedagógicos.

### 6.5. Páginas y Enlaces Web (`LINK`)
* **Estrategia de chunking:** Limpieza de boilerplate (Jsoup / Boilerpipe) descartando navbars, footers, menús de navegación y anuncios.
* **Caso borde 1 (Single Page Applications / SPA en React o Angular):** Páginas web que dependen 100% de JavaScript en el cliente para renderizar y cuyo HTML crudo es solo `<div id="root"></div>`. El extractor detecta un DOM semánticamente vacío y rechaza de inmediato con `SPA_REQUIRES_JAVASCRIPT` (*"El enlace requiere ejecución de JavaScript para mostrar contenido. Subí el material en formato PDF o exportación"*).
* **Caso borde 2 (Paredes de pago / Paywalls y Bot-Challenges):** Enlaces a artículos científicos en IEEE, Springer o Medium protegidos por paywall o Cloudflare. El extractor captura el status 401/403 o la pantalla de login y emite `ACCESS_PROTECTED_BY_PAYWALL`.

### 6.6. Videos y Contenido Audiovisual (`VIDEO_EXTERNAL` / YouTube)
* **Estrategia de chunking:** Chunking por bloques temporales (*Timestamp chunking*) de 60 a 90 segundos de duración, guardando el segundo inicial: `[Video: https://youtu.be/...#t=120]`. Esto permite al tutor responder con citas exactas al minuto del video.
* **Caso borde 1 (Videos con subtítulos autogenerados deficientes):** Subtítulos automáticos de YouTube con tasa de confianza fonética baja o sin puntuación. El limpiador de transcripciones (`TranscriptSanitizer`) reinserta saltos de oración básicos antes del chunking.
* **Caso borde 2 (Videos privados o restringidos por dominio):** Un video en modo *"No listado (Unlisted)"* funciona correctamente si tiene subtítulos; pero un video *"Privado"* o restringido por edad falla con HTTP 403. Se mapea a `VIDEO_PRIVATE_OR_RESTRICTED`.

### 6.7. Imágenes y Diagramas (`PNG`, `JPG`, `WEBP`)
* **Caso borde 1 (Diagramas de arquitectura / UML / Flowcharts):** Diagramas conceptuales con texto disperso (nombres de clases, flechas). Si el sistema no tiene habilitado OCR de alta fidelidad, se rechaza formalmente con `DIAGRAM_WITHOUT_TEXT` para evitar alucinaciones.
* **Caso borde 2 (Capturas de pantalla de código):** Docentes que suben una foto de su pantalla con código en lugar del archivo `.java` o `.py`. Se rechaza con `IMAGE_CODE_SCREENSHOT` indicando: *"Subí el código en formato texto o repositorio, no como imagen"*).

### 6.8. Secciones Editoriales (`SECTION` / HTML y Markdown)
* **Estrategia de chunking:** Chunking semántico por etiquetas de encabezado `<h1>`-`<h6>` y bloques de código ````.
* **Caso borde 1 (Incrustaciones multimedia dentro de la sección):** Secciones que contienen `<iframe>` de YouTube, videos incrustados o animaciones interactivas. El parser extrae el texto circundante y los títulos del recurso embebido, descartando tags ejecutables potencialmente inseguros.
* **Caso borde 2 (Secciones vacías o en borrador):** Secciones creadas que solo tienen el título ("Unidad 4 - En construcción"). Se descartan con `SECTION_EMPTY_OR_DRAFT` sin generar chunks vacíos.

---

## 7. Trazabilidad AC ↔ Unidades ↔ Pruebas

| Criterio de Aceptación | Unidad de Trabajo | Pruebas de Verificación |
|---|---|---|
| **AC1 (Diagnósticos Granulares)** | WU-1, WU-2 | `RagJobFailureClassifierTest`, `RagMaterialResultEventsIT` |
| **AC2 (Shadow Indexing)** | WU-4 | `RagIngestionRetryFlowIT`, `RagUploadTransactionIT` |
| **AC3 (Orden Monotónico)** | WU-3 | `CourseMaterialConsumerTest`, `RagMaterialVersionGuardTest` |
| **AC4 (Recuperabilidad DLQ)** | WU-4 | `RagIngestionRetryFlowIT#aMaterialThatEndedInTheDeadLetterQueueCanBeQueuedAgain` |
| **AC5 (Heurísticas por Tipo)** | WU-5 | `TikaDocumentExtractionAdapterTest`, `VideoTranscriptExtractionAdapterTest`, `GitHubRepositoryExtractorTest` |

---

## 8. Gates de Calidad

Antes de finalizar la implementación en la rama propuesta:
1. `git diff --check` limpio.
2. `./mvnw clean compile` exitoso.
3. `./mvnw verify` con 0 violaciones en Checkstyle y PMD.
4. `./mvnw jacoco:report` con cobertura de código ≥ 90% en los paquetes afectados.
