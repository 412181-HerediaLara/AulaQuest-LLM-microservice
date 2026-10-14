package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the deferred evaluation queue. */
public interface DeferredEvaluationPort {
  /** Enqueues an attempt that could not be evaluated.
   * @param attempt deferred attempt data
   * @param reason deferred reason code
   * @param nextRetryAt earliest moment to retry
   */
  void enqueue(DeferredRetryAttempt attempt, String reason, Instant nextRetryAt);

  /** Marks the attempt row as completed.
   * @param attemptId attempt whose row closes
   * @return incident id carried by the closed row, if any
   */
  Optional<UUID> markCompleted(UUID attemptId);

  /** Counts open deferred rows of an incident.
   * @param incidentId incident to inspect
   * @return number of still open rows
   */
  int countOpenByIncident(UUID incidentId);
}
