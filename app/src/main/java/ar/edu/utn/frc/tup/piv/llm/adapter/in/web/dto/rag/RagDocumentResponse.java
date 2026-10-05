package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Documento RAG en snake_case devuelto por POST /rag/documents/sample.
public record RagDocumentResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("uploaded_at") OffsetDateTime uploadedAt,
    @JsonProperty("file_name") String fileName,
    @JsonProperty("file_size_bytes") long fileSizeBytes,
    @JsonProperty("page_count") int pageCount,
    @JsonProperty("chunk_count") int chunkCount,
    @JsonProperty("preview_text") String previewText,
    boolean active) {

  /** @param document documento de dominio.
   * @return el DTO de frontera equivalente. */
  public static RagDocumentResponse from(RagDocument document) {
    return new RagDocumentResponse(
        document.id(),
        document.courseCohortId(),
        document.uploadedAt(),
        document.fileName(),
        document.fileSizeBytes(),
        document.pageCount(),
        document.chunkCount(),
        document.previewText(),
        document.active());
  }
}
