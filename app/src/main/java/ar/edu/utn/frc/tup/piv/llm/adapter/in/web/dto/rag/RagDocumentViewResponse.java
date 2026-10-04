package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Frontera HTTP en snake_case del documento RAG listado/subido, con el avance
 * de su indexación ({@code #3948}). Aplana {@link RagDocument} (mismos campos
 * al mismo nivel que siempre) sin exponer el tipo de dominio. */
public record RagDocumentViewResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("uploaded_at") OffsetDateTime uploadedAt,
    @JsonProperty("file_name") String fileName,
    @JsonProperty("file_size_bytes") long fileSizeBytes,
    @JsonProperty("page_count") int pageCount,
    @JsonProperty("chunk_count") int chunkCount,
    @JsonProperty("preview_text") String previewText,
    boolean active,
    @JsonProperty("pending_chunks") int pendingChunks) {

  /** @param document documento de dominio.
   * @param pendingChunks fragmentos sin vector del modelo activo (0 = ok).
   * @return el DTO de frontera equivalente. */
  public static RagDocumentViewResponse from(RagDocument document, int pendingChunks) {
    return new RagDocumentViewResponse(
        document.id(),
        document.courseCohortId(),
        document.uploadedAt(),
        document.fileName(),
        document.fileSizeBytes(),
        document.pageCount(),
        document.chunkCount(),
        document.previewText(),
        document.active(),
        pendingChunks);
  }
}
