package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Trabajo de ingesta asíncrona para la interfaz docente (HU #4008), en
// snake_case.
// No expone `url`: es la URL de descarga interna del Gateway y no debe llegar
// al docente.
public record RagIngestionJobResponse(
    @JsonProperty("id") UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("content_id") String contentId,
    @JsonProperty("source_type") String sourceType,
    @JsonProperty("version") int version,
    @JsonProperty("state") String state,
    @JsonProperty("attempts") int attempts,
    @JsonProperty("last_error") String lastError,
    @JsonProperty("created_at") OffsetDateTime createdAt,
    @JsonProperty("updated_at") OffsetDateTime updatedAt,
    @JsonProperty("document_id") UUID documentId) {

  /** @param job trabajo de ingesta de dominio.
   * @return el DTO de frontera equivalente. */
  public static RagIngestionJobResponse from(RagIngestionJob job) {
    return new RagIngestionJobResponse(
        job.id(),
        job.courseCohortId(),
        job.contentId(),
        job.sourceType().name(),
        job.version(),
        job.state().name(),
        job.attempts(),
        job.lastError(),
        job.createdAt(),
        job.updatedAt(),
        job.documentId());
  }
}
