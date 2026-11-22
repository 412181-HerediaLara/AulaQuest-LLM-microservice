package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.OpenEvaluatorIncident;
import ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts the deferred queue and incident tables to the application ports. */
@Component
public final class EvaluationOutcomePersistenceAdapter
    implements DeferredEvaluationPort, EvaluatorIncidentPort {
  /** Repositorio de la cola de evaluación diferida. */
  private final DeferredEvaluationRepository deferred;
  /** Repositorio de incidentes de evaluador caído. */
  private final EvaluatorIncidentRepository incidents;

  /** @param deferredParam repositorio de la cola diferida
   * @param incidentsParam repositorio de incidentes del evaluador */
  public EvaluationOutcomePersistenceAdapter(
      DeferredEvaluationRepository deferredParam,
      EvaluatorIncidentRepository incidentsParam) {
    this.deferred = deferredParam;
    this.incidents = incidentsParam;
  }

  @Override
  public Optional<Instant> deferredSince(UUID attemptId) {
    return deferred.createdAtOf(attemptId);
  }

  @Override
  public void enqueue(DeferredRetryAttempt attempt, String reason, Instant nextRetryAt) {
    deferred.enqueue(
        new DeferredEvaluationRepository.DeferredAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript(),
            attempt.incidentId()),
        reason,
        nextRetryAt);
  }

  @Override
  public void park(DeferredRetryAttempt attempt, String reason) {
    deferred.park(
        new DeferredEvaluationRepository.DeferredAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript(),
            attempt.incidentId()),
        reason);
  }

  @Override
  public List<UUID> parkedCohorts(String reason, int limit) {
    return deferred.parkedCohorts(reason, limit);
  }

  @Override
  public List<UUID> parkedCohortsAfter(String reason, UUID after, int limit) {
    return deferred.parkedCohortsAfter(reason, after, limit);
  }

  @Override
  public int wakeParked(UUID courseCohortId, String reason) {
    return deferred.wakeParked(courseCohortId, reason);
  }

  @Override
  public List<UUID> completeParked(UUID courseCohortId, String reason) {
    return deferred.completeParked(courseCohortId, reason);
  }

  @Override
  public Optional<UUID> markCompleted(UUID attemptId) {
    return deferred.markCompleted(attemptId);
  }

  @Override
  public int countOpenByIncident(UUID incidentId) {
    return deferred.countOpenByIncident(incidentId);
  }

  @Override
  public Optional<OpenEvaluatorIncident> openIncidentIfNone(String reasonCode, UUID deploymentId) {
    return incidents.openIncidentIfNone(reasonCode, deploymentId).map(this::toModel);
  }

  @Override
  public Optional<OpenEvaluatorIncident> findOpenIncident() {
    return incidents.findOpenIncident().map(this::toModel);
  }

  @Override
  public boolean resolveIncident(UUID incidentId) {
    return incidents.resolveIncident(incidentId);
  }

  private OpenEvaluatorIncident toModel(EvaluatorIncidentRepository.EvaluatorIncident incident) {
    return new OpenEvaluatorIncident(
        incident.id(), incident.deploymentId(), incident.reasonCode(), incident.openedAt());
  }

  @Override
  public List<ParkedAttempt> parkedAttemptsAfter(String reason, UUID after, int limit) {
    return deferred.parkedAttemptsAfter(reason, after, limit);
  }

  @Override
  public boolean wakeParkedAttempt(UUID attemptId, String reason) {
    return deferred.wakeParkedAttempt(attemptId, reason);
  }
}
