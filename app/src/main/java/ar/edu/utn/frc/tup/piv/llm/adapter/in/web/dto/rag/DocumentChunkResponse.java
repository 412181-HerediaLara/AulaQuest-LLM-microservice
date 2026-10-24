package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

// Fragmento indexado de un documento RAG expuesto en snake_case.
public record DocumentChunkResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("document_id") UUID documentId,
    @JsonProperty("document_name") String documentName,
    @JsonProperty("page_number") int pageNumber,
    @JsonProperty("chunk_index") int chunkIndex,
    String content,
    @JsonProperty("similarity_score") double similarityScore,
    @JsonProperty("section_title") String sectionTitle,
    @JsonProperty("source_path") String sourcePath,
    @JsonProperty("source_revision") String sourceRevision) {

  /** @param chunk fragmento de dominio.
   * @return el DTO de frontera equivalente. */
  public static DocumentChunkResponse from(DocumentChunk chunk) {
    return new DocumentChunkResponse(
        chunk.id(),
        chunk.courseCohortId(),
        chunk.documentId(),
        chunk.documentName(),
        chunk.pageNumber(),
        chunk.chunkIndex(),
        chunk.contentText(),
        chunk.similarityScore(),
        chunk.sectionTitle(),
        chunk.sourcePath(),
        chunk.sourceRevision());
  }
}
