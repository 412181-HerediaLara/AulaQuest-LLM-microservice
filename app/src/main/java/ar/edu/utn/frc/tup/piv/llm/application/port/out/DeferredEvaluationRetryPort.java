package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Persistence operations required by deferred evaluation retries. */
public interface DeferredEvaluationRetryPort {
  /** @return retry policy read from the current row */
  DeferredRetryConfiguration currentPolicy();

  /** @param limit maximum rows to claim
   * @param lease duration of the claim lease
   * @return due deferred attempts */
  List<DeferredRetryEntry> claimDueRetries(int limit, Duration lease);

  /** @param lease duration of the claim lease
   * @return stale RUNNING rows returned to the queue */
  List<DeferredRetryEntry> releaseStaleRunning(Duration lease);

  /** @param attemptId claimed attempt
   * @param leaseId lease being renewed
   * @param lease new lease duration
   * @return whether the lease still belonged to the caller */
  boolean renewLease(UUID attemptId, UUID leaseId, Duration lease);

  /** @param attemptId intento
   * @param leaseId propietario
   * @return si conserva permiso para finalizar bajo lock de fila */
  boolean lockLease(UUID attemptId, UUID leaseId);

  /** @param attemptId attempt that failed
   * @param reason blind failure reason
   * @param nextRetryAt earliest next retry
   * @return whether the attempt exhausted its retries */
  boolean recordRetryFailure(UUID attemptId, String reason, Instant nextRetryAt);

  /** @return deferred rows grouped by state */
  Map<String, Long> countsByState();
}
