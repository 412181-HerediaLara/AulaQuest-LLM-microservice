package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Documento RAG listado/subido con su avance de indexación, en snake_case
// (contrato v1 de la interfaz docente, HU #4008). Compatibilidad hacia atrás:
// `uploaded_at`, `file_name` y `pending_chunks` siguen emitiéndose (deprecados)
// junto a sus nombres nuevos `created_at`, `filename` y
// `pending_reindex_chunks`.
public record RagDocumentViewResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("filename") String fileName,
    @JsonProperty("source_type") String sourceType,
    boolean active,
    int version,
    @JsonProperty("page_count") int pageCount,
    @JsonProperty("chunk_count") int chunkCount,
    @JsonProperty("pending_reindex_chunks") int pendingReindexChunks,
    @JsonProperty("created_at") OffsetDateTime createdAt,
    @JsonProperty("file_size_bytes") long fileSizeBytes,
    @JsonProperty("preview_text") String previewText) {

  /** @param document documento de dominio.
   * @param pendingReindexChunks fragmentos sin vector del modelo activo (0 = ok).
   * @return el DTO de frontera equivalente. */
  public static RagDocumentViewResponse from(RagDocument document, int pendingReindexChunks) {
    return new RagDocumentViewResponse(
        document.id(),
        document.courseCohortId(),
        document.fileName(),
        document.sourceType(),
        document.active(),
        document.version(),
        document.pageCount(),
        document.chunkCount(),
        pendingReindexChunks,
        document.uploadedAt(),
        document.fileSizeBytes(),
        document.previewText());
  }

  /** @return alias deprecado de {@code created_at} (contrato v1 previo). */
  @JsonProperty("uploaded_at")
  public OffsetDateTime uploadedAt() {
    return createdAt;
  }

  /** @return alias deprecado de {@code filename} (contrato v1 previo). */
  @JsonProperty("file_name")
  public String legacyFileName() {
    return fileName;
  }

  /** @return alias deprecado de {@code pending_reindex_chunks} (contrato v1 previo). */
  @JsonProperty("pending_chunks")
  public int pendingChunks() {
    return pendingReindexChunks;
  }
}
