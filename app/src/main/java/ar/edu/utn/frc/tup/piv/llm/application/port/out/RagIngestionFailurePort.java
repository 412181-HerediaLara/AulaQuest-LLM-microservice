package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Closes and recovers asynchronous RAG ingestion jobs. */
public interface RagIngestionFailurePort {
  /** @param id job identifier
   * @param attempts consumed attempts
   * @param reason failure reason
   * @return whether the job was marked as failed
   */
  boolean markFailed(UUID id, int attempts, String reason);

  /** @param id job identifier
   * @param documentId indexed document identifier
   * @return whether the job was marked as succeeded
   */
  boolean markSucceeded(UUID id, UUID documentId);

  /** @param id job identifier
   * @param attempts consumed attempts
   * @param reason discard reason
   * @return whether the job was discarded
   */
  boolean markDeadLetter(UUID id, int attempts, String reason);

  /** @param staleBefore threshold for orphaned running jobs
   * @param maxAttempts attempts before discard
   * @param retryDelay delay before requeueing
   * @return jobs discarded after exhausting their attempts
   */
  List<RagIngestionJob> recoverStaleRunning(
      OffsetDateTime staleBefore, int maxAttempts, Duration retryDelay);
}
