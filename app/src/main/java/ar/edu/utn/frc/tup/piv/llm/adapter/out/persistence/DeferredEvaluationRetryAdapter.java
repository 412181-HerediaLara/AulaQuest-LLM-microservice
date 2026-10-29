package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationRetryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationLeasePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Adapts deferred evaluation persistence to the retry application port. */
@Component
public final class DeferredEvaluationRetryAdapter implements DeferredEvaluationRetryPort, EvaluationLeasePort {
  /** Repositorio de la cola de evaluación diferida. */
  private final DeferredEvaluationRepository repository;

  /** @param repositoryParam repositorio de la cola diferida */
  public DeferredEvaluationRetryAdapter(DeferredEvaluationRepository repositoryParam) {
    this.repository = repositoryParam;
  }

  @Override
  public DeferredRetryConfiguration currentPolicy() {
    var policy = repository.currentPolicy();
    return new DeferredRetryConfiguration(
        policy.maxRetries(), policy.backoffBase(), policy.backoffMaximum());
  }

  @Override
  public List<DeferredRetryEntry> claimDueRetries(int limit, Duration lease) {
    return repository.claimDueRetries(limit, lease).stream().map(this::toModel).toList();
  }

  @Override
  public List<DeferredRetryEntry> releaseStaleRunning(Duration lease) {
    return repository.releaseStaleRunning(lease).stream().map(this::toModel).toList();
  }

  @Override
  public boolean renewLease(UUID attemptId, UUID leaseId, Duration lease) {
    return repository.renewLease(attemptId, leaseId, lease);
  }

  @Override
  public Optional<UUID> claimInitial(ClosedAttempt attempt, Duration lease) {
    return repository.claimInitial(new DeferredEvaluationRepository.DeferredAttempt(
        attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(), attempt.challengeId(), attempt.transcript(), null), lease);
  }

  @Override
  public boolean lockLease(UUID attemptId, UUID leaseId) {
    return repository.lockLease(attemptId, leaseId);
  }

  @Override
  public boolean completed(UUID attemptId) {
    return repository.findByAttemptId(attemptId)
        .map(row -> DeferredEvaluationRepository.COMPLETED.equals(row.state())).orElse(false);
  }

  @Override
  public boolean recordRetryFailure(UUID attemptId, String reason, Instant nextRetryAt) {
    return repository.recordRetryFailure(attemptId, reason, nextRetryAt);
  }

  @Override
  public Map<String, Long> countsByState() {
    return repository.countsByState();
  }

  private DeferredRetryEntry toModel(
      DeferredEvaluationRepository.DeferredEvaluationEntry entry) {
    var attempt = entry.attempt();
    return new DeferredRetryEntry(
        new DeferredRetryAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript(),
            attempt.incidentId()),
        entry.retryCount(),
        entry.state(),
        entry.leaseId(),
        entry.organizationId());
  }
}
