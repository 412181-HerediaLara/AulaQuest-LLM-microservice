# SDD — Paginación de Fragmentos de Documentos RAG (`GET /rag/documents/{id}/chunks`)

- **Rama:** `feature/rag-sections`
- **Servicio:** `llm-service` (Tema 07)
- **Estado:** Diseñado — Listo para implementación
- **Issue relacionada:** [#407 — perf(llm): paginar GET /rag/documents/{id}/chunks](https://github.com/2026-P4-BE/tpi-llm/issues/407)
- **Documentos relacionados:**
  - [`docs/03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md`](file:///home/lara/Repos/TPI/tpi-llm/docs/03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md)
  - [`docs/contracts/llm-service.openapi.yaml`](file:///home/lara/Repos/TPI/tpi-llm/docs/contracts/llm-service.openapi.yaml)
  - [`AGENTS.md`](file:///home/lara/Repos/TPI/tpi-llm/AGENTS.md)

---

## 1. Contexto y Problema

El endpoint `GET /api/llm/v1/rag/documents/{id}/chunks` expuesto en `RagController` lista los fragmentos de texto indexados de un documento específico.

### Diagnóstico de Rendimiento y Escalabilidad
1. **Volumen de datos por documento:** A diferencia del catálogo de documentos de una cohorte (que suele tener entre 5 y 30 archivos), un documento técnico o académico de 50 a 200 páginas genera entre **500 y 4.000 chunks**.
2. **Respuesta no acotada:** El contrato actual devuelve un arreglo plano `List<DocumentChunkResponse>` sin parámetros de paginación (`page` / `size`), transfiriendo entre **3 MB y 15 MB** de texto y metadatos por llamada.
3. **Impacto:** Provoca saturación en la serialización HTTP, retención prolongada en memoria heap y riesgo de `OutOfMemoryError` ante consultas concurrentes de inspección.

---

## 2. Decisiones de Diseño

### D1 — Estructura del Envoltorio JSON (`PagedResult` snake_case)
Se adopta el formato estándar REST del servicio para recursos paginados:
```json
{
  "content": [
    {
      "id": "e9c646b9-3990-4c65-8b32-0c9f80a3c261",
      "course_cohort_id": "0d20d754-0eb7-40da-bbcf-2c2627a85e82",
      "document_id": "848972ec-55a2-4a0b-80df-47963ecfaeef",
      "document_name": "guia-practica.pdf",
      "page_number": 1,
      "chunk_index": 0,
      "content": "Texto del fragmento...",
      "similarity_score": 0.0,
      "section_title": "Introducción",
      "source_path": null,
      "source_revision": null
    }
  ],
  "page": 0,
  "size": 50,
  "total_elements": 284,
  "total_pages": 6
}
```
Todas las propiedades del envelope y de los elementos utilizan `snake_case`, alineadas con la convención del módulo RAG.

### D2 — Contrato OpenAPI formalmente paginado (Opción A)
Dado que el relevamiento confirmó que no existen clientes consumidores en el frontend central ni en microservicios externos, se actualiza formalmente la operación `listRagDocumentChunks` en `llm-service.openapi.yaml` para que retorne el objeto paginado. Si una llamada omite los query params, el servidor aplica automáticamente los valores por defecto.

### D3 — Parámetros Defensivos y Límites
- `page`: Base 0. Default: `0`. Si `page < 0`, se normaliza a `0`.
- `size`: Default: `50`. Mínimo: `1`.
- `max_size`: Tope duro de seguridad en `200`. Si un llamador solicita `size > 200`, se recorta defensivamente a `200` para evitar saturación voluntaria.
- Páginas fuera de rango: Si `page >= total_pages`, se retorna una lista `content` vacía con `total_elements` y `total_pages` correspondientes (evitando 404).

### D4 — Ordenamiento Determinista Inmutable
Los fragmentos representan una secuencia lógica de lectura y vectorización. Se ordenan de forma estricta y única por:
```sql
ORDER BY c.chunk_index ASC
```
No se expone parámetro `sort` para garantizar consistencia y predictibilidad en la reconstrucción del material.

### D5 — Persistencia sin DDL / Flyway
La tabla `llm.rag_chunks` ya cuenta con el índice `rag_chunks_document_idx ON rag_chunks (document_id)`. Dado que la consulta siempre filtra por un único `document_id`, Postgres filtra rápidamente los registros del documento y el ordenamiento por `chunk_index ASC` se ejecuta en memoria en menos de 1 ms. No se requieren scripts Flyway, cumpliendo con la regla de guardarraíl de `AGENTS.md` (§3.1).

---

## 3. Especificación Técnica por Capas

```mermaid
flowchart TD
    Client["Cliente HTTP"] -->|GET /rag/documents/{id}/chunks?page=0&size=50| Controller["RagController\n(adapter.in.web)"]
    Controller -->|getChunks(documentId, page, size)| Service["RagIngestionService\n(application.service)"]
    Service -->|getChunks(documentId, page, size)| Port["MaterialIndexPort / VectorStorePort\n(application.port.out)"]
    Port -->|getChunks(documentId, page, size)| Adapter["PgVectorStoreAdapter\n(adapter.out.persistence)"]
    Adapter -->|SELECT ... LIMIT ? OFFSET ?\nSELECT count(*)| DB[("PostgreSQL: llm.rag_chunks")]
    Adapter -->|DocumentChunkPage| Port
    Port -->|DocumentChunkPage| Service
    Service -->|DocumentChunkPage| Controller
    Controller -->|DocumentChunkPageResponse| Client
```

### 3.1 Capa Web (`adapter.in.web`)
- **Controlador:** [`RagController.java`](file:///home/lara/Repos/TPI/tpi-llm/app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/RagController.java):
  ```java
  @GetMapping("/documents/{id}/chunks")
  public DocumentChunkPageResponse chunks(
      @PathVariable UUID id,
      @RequestParam(name = "page", defaultValue = "0") int page,
      @RequestParam(name = "size", defaultValue = "50") int size) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    authorizeDocument(id, actor);
    int boundedSize = Math.max(1, Math.min(size, 200));
    int boundedPage = Math.max(0, page);
    DocumentChunkPage chunkPage = ingestion.getChunks(id, boundedPage, boundedSize);
    return DocumentChunkPageResponse.from(chunkPage);
  }
  ```
- **DTO de Respuesta:** `DocumentChunkPageResponse.java` en `ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag`:
  ```java
  public record DocumentChunkPageResponse(
      List<DocumentChunkResponse> content,
      int page,
      int size,
      @JsonProperty("total_elements") long totalElements,
      @JsonProperty("total_pages") int totalPages) {
    public static DocumentChunkPageResponse from(DocumentChunkPage domainPage) {
      return new DocumentChunkPageResponse(
          domainPage.content().stream().map(DocumentChunkResponse::from).toList(),
          domainPage.page(),
          domainPage.size(),
          domainPage.totalElements(),
          domainPage.totalPages());
    }
  }
  ```

### 3.2 Capa de Dominio y Puertos (`domain.rag` / `port.out`)
- **Nuevo Modelo de Dominio:** `DocumentChunkPage.java`:
  ```java
  public record DocumentChunkPage(
      List<DocumentChunk> content,
      int page,
      int size,
      long totalElements,
      int totalPages) {
    public static DocumentChunkPage of(List<DocumentChunk> content, int page, int size, long totalElements) {
      int totalPages = size > 0 ? (int) Math.ceil((double) totalElements / size) : 0;
      return new DocumentChunkPage(content != null ? content : List.of(), page, size, totalElements, totalPages);
    }
  }
  ```
- **Firma en Puertos:**
  - `MaterialIndexPort.java`: `DocumentChunkPage getChunks(UUID documentId, int page, int size)`
  - `VectorStorePort.java`: `DocumentChunkPage getChunks(UUID documentId, int page, int size)`
  - `ConfigurableMaterialIndexer.java`: delega a `vectorStore.getChunks(documentId, page, size)`.

### 3.3 Capa de Aplicación (`application.service`)
- `RagIngestionService.java`:
  ```java
  public DocumentChunkPage getChunks(UUID id, int page, int size) {
    return materialIndex.getChunks(id, page, size);
  }
  ```

### 3.4 Capa de Persistencia (`adapter.out.persistence`)
- `PgVectorStoreAdapter.java`:
  ```java
  @Override
  public DocumentChunkPage getChunks(UUID documentId, int page, int size) {
    Long total = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?",
        Long.class,
        documentId);
    long totalElements = total != null ? total : 0L;
    if (totalElements == 0 || (long) page * size >= totalElements) {
      return DocumentChunkPage.of(List.of(), page, size, totalElements);
    }
    int offset = page * size;
    List<DocumentChunk> chunks = jdbc.query(
        "select c.id, d.course_cohort_id, c.document_id, c.document_name, c.page_number,"
            + " c.chunk_index, c.content, c.section_title, c.page_type, c.image_ref,"
            + " c.source_path, c.source_revision from"
            + " llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id"
            + " where c.document_id = ? order by c.chunk_index asc limit ? offset ?",
        (rs, row) -> mapChunk(rs),
        documentId, size, offset);
    return DocumentChunkPage.of(chunks, page, size, totalElements);
  }
  ```

---

## 4. Contrato OpenAPI (`llm-service.openapi.yaml`)

Actualización bajo el path `/rag/documents/{id}/chunks`:
- Parámetros query opcionales:
  - `page`: `schema: { type: integer, default: 0, minimum: 0 }`
  - `size`: `schema: { type: integer, default: 50, minimum: 1, maximum: 200 }`
- Respuesta `200 OK`: Esquema de objeto paginado con propiedades `content`, `page`, `size`, `total_elements`, `total_pages`.

---

## 5. Estrategia de Pruebas y Validación (Gate de Calidad)

1. **Pruebas Unitarias de Controlador (`RagControllerTest`):**
   - Validación de defaults (`page=0`, `size=50`).
   - Normalización de valores negativos y recorte del tope `max_size=200`.
   - Mapeo fiel al DTO `DocumentChunkPageResponse`.
2. **Pruebas de Persistencia (`PgVectorStoreAdapterTest`):**
   - Comportamiento de paginado (`page 0`, `page 1`).
   - Verificación de `total_elements` y `total_pages`.
   - Consulta sobre documento sin fragmentos (retorna página vacía).
   - Verificación del ordenamiento por `chunk_index ASC`.
3. **Pruebas de Integración (IT):**
   - Verificación del endpoint HTTP `/rag/documents/{id}/chunks` con autenticación y permisos (`llm.rag.read`).
4. **Gate de Calidad Inviolable:**
   ```bash
   ./mvnw clean compile
   ./mvnw test -Dtest=RagControllerTest,PgVectorStoreAdapterTest
   ./mvnw verify
   ./mvnw jacoco:report
   ```
   Garantizando que la cobertura global se mantenga **>= 90%** y sin violaciones de Checkstyle ni PMD.
