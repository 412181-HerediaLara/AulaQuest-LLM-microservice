package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import java.util.Optional;
import java.util.UUID;

/** Enqueues and reads asynchronous material ingestion jobs. */
public interface RagMaterialIngestionQueuePort {
  /** @param courseCohortId owning cohort
   * @param source source material and trace context
   * @return queued job, or empty when one is already pending
   */
  default Optional<RagIngestionJob> enqueue(UUID courseCohortId, RagIngestionJob.Source source) {
    return enqueue(courseCohortId, source, null);
  }

  /** @param courseCohortId owning cohort
   * @param source source material and trace context
   * @param section inline section content, or {@code null}
   * @return queued job, or empty when one is already pending
   */
  Optional<RagIngestionJob> enqueue(
      UUID courseCohortId, RagIngestionJob.Source source, SectionContent section);

  /** @param jobId job identifier
   * @return matching job when present
   */
  Optional<RagIngestionJob> findById(UUID jobId);
}
