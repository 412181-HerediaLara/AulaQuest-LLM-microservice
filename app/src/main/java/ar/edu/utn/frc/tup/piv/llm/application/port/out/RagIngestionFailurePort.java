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

  /** Recupera los trabajos RUNNING huérfanos.
   * @param staleBefore umbral de antigüedad
   * @param maxAttempts intentos antes de descartar
   * @param retryDelay espera antes de reencolar
   * @return descartados y reencolados, con su diagnóstico */
  RecoveredJobs recoverStaleRunning(
      OffsetDateTime staleBefore, int maxAttempts, Duration retryDelay);

  /** Resultado de recuperar trabajos huérfanos.
   * @param discarded trabajos que agotaron intentos y quedaron en Dead-Letter
   * @param requeued trabajos que volvieron a la cola para otro intento */
  record RecoveredJobs(List<RagIngestionJob> discarded, List<RagIngestionJob> requeued) {

    /** @return si no hubo ningún trabajo huérfano recuperado */
    public boolean isEmpty() {
      return discarded.isEmpty() && requeued.isEmpty();
    }
  }
}
