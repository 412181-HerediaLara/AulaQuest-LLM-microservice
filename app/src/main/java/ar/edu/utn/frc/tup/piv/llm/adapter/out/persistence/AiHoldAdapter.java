package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Retención de política de las evaluaciones diferidas y de los prácticos en
 * espera, sobre las tablas del servicio. */
@Component
public final class AiHoldAdapter implements AiHoldPort {
  /** Cola de evaluaciones diferidas. */
  private final DeferredEvaluationRepository evaluations;
  /** Acceso JDBC a las operaciones de inferencia. */
  private final JdbcTemplate jdbc;

  /** @param evaluationsParam cola de evaluaciones diferidas
   * @param jdbcParam acceso JDBC a la base del servicio */
  public AiHoldAdapter(DeferredEvaluationRepository evaluationsParam, JdbcTemplate jdbcParam) {
    this.evaluations = evaluationsParam;
    this.jdbc = jdbcParam;
  }

  @Override
  public void holdEvaluation(DeferredRetryAttempt attempt, String cause, Instant until) {
    evaluations.hold(new DeferredEvaluationRepository.DeferredAttempt(attempt.attemptId(), attempt.courseCohortId(),
        attempt.learnerId(), attempt.challengeId(), attempt.transcript(), attempt.incidentId()), cause, until);
  }

  @Override
  public List<UUID> heldEvaluationCohorts(int limit) {
    return evaluations.heldCohorts(limit);
  }

  @Override
  public int wakeEvaluations(UUID course) {
    return evaluations.wakeHeld(course);
  }

  @Override
  public List<DeferredRetryEntry> expireEvaluations(int limit) {
    return evaluations.expireHolds(limit).stream().map(entry -> new DeferredRetryEntry(
        new DeferredRetryAttempt(entry.attempt().attemptId(), entry.attempt().courseCohortId(),
            entry.attempt().learnerId(), entry.attempt().challengeId(), entry.attempt().transcript(),
            entry.attempt().incidentId()),
        entry.retryCount(), entry.state(), entry.leaseId(), entry.organizationId())).toList();
  }

  @Override
  public List<UUID> heldPracticalCohorts(int limit) {
    return jdbc.queryForList("select distinct course_cohort_id from llm.inference_operations"
        + " where status = 'WAITING' and ai_hold_until is not null limit ?", UUID.class, limit);
  }

  @Override
  public int wakePracticals(UUID course) {
    return jdbc.update("update llm.inference_operations set lease_until = null"
        + " where course_cohort_id = ? and status = 'WAITING' and ai_hold_until is not null", course);
  }
}
