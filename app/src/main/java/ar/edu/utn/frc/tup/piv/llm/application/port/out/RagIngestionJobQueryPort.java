package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads and retries asynchronous RAG ingestion jobs. */
public interface RagIngestionJobQueryPort {
  /** @param courseCohortId owning cohort
   * @return jobs ordered newest first
   */
  List<RagIngestionJob> findByCourseCohortId(UUID courseCohortId);

  /** @param id job identifier
   * @return matching job when present
   */
  Optional<RagIngestionJob> findById(UUID id);

  /** @param id failed job identifier
   * @return whether the job was requeued
   */
  boolean retryFailed(UUID id);
}
