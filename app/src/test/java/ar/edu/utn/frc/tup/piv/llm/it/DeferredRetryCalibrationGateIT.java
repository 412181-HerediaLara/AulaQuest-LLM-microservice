package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** US #4463 (tarea #761): el reintento de un intento diferido vuelve a consultar la
 * calibración de su desafío antes de invocar al modelo, contra la base real. */
class DeferredRetryCalibrationGateIT extends AbstractIntegrationIT {

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private DeferredEvaluationRetryWorker worker;
  @Autowired private DeferredEvaluationRepository deferred;
  @Autowired private EvaluationAvailabilityService availability;
  @Autowired private PlatformTransactionManager transactionManager;

  @BeforeEach
  void cleanStateAndTurnTheGateOn() {
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
    ReflectionTestUtils.setField(availability, "gateEnabled", true);
  }

  @AfterEach
  void turnTheGateOffAndRestoreTheEvaluator() {
    ReflectionTestUtils.setField(availability, "gateEnabled", false);
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
  }

  @Test
  void aDeferredAttemptStoresItsChallengeAndReadsItBack() {
    UUID challengeId = UUID.randomUUID();
    ClosedAttempt attempt = deferredAttempt(challengeId);

    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().attempt().challengeId())
        .isEqualTo(challengeId);
  }

  @Test
  void aRetryWhoseCalibrationIsNoLongerValidDoesNotScoreAndWaitsInTheCalibrationQueue() {
    UUID challengeId = UUID.randomUUID();
    UUID courseId = seedAssignedCalibration(challengeId);
    ClosedAttempt attempt = deferredAttempt(challengeId);
    jdbc.update("DELETE FROM llm.active_calibrations WHERE course_id = ?", courseId);
    evaluatorUpAndDue(attempt);

    worker.retryDue();

    var row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("COMPLETED");
    assertThat(row.attempt().transcript()).as("la transcripción se purga al cerrar").isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT idempotency_key FROM llm.pending_evaluations WHERE attempt_id = ?",
                UUID.class,
                attempt.attemptId()))
        .isEqualTo(attempt.attemptId());
    assertThat(outboxCount("SCORE_DEFERRED", attempt)).as("solo el de la primera pasada").isEqualTo(1);
    assertThat(outboxCount("SCORE_CALCULATED", attempt)).isZero();
    assertThat(publishedCount(attempt)).isZero();
  }

  @Test
  void anAttemptResolvedBeforeTheRetryIsNotQueuedForCalibration() {
    UUID challengeId = UUID.randomUUID();
    UUID courseId = seedAssignedCalibration(challengeId);
    ClosedAttempt attempt = deferredAttempt(challengeId);
    // Un propietario válido lo resuelve antes de una reentrega/reintento tardío.
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
    evaluatorUpAndDue(attempt);
    worker.retryDue();
    assertThat(publishedCount(attempt)).isEqualTo(1);
    jdbc.update("DELETE FROM llm.active_calibrations WHERE course_id = ?", courseId);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET state = 'DEFERRED', transcript = ?::jsonb,"
            + " next_retry_at = now() - interval '1 second',"
            + " next_attempt_at = now() - interval '1 second' WHERE attempt_id = ?",
        "[{\"role\":\"user\",\"content\":\"hola\"}]",
        attempt.attemptId());

    worker.retryDue();

    assertThat(queuedForCalibration(attempt)).as("no se encola lo ya resuelto").isZero();
    assertThat(publishedCount(attempt)).isEqualTo(1);
  }

  @Test
  void aRetryWhoseChallengeHasNoCalibrationAssignedCountsAsFailedAndKeepsTheTranscript() {
    ClosedAttempt attempt = deferredAttempt(UUID.randomUUID());
    evaluatorUpAndDue(attempt);

    worker.retryDue();

    var row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("DEFERRED");
    assertThat(row.retryCount()).isEqualTo(1);
    assertThat(row.lastReason()).isEqualTo("CALIBRATION_NOT_ASSIGNED");
    assertThat(row.attempt().transcript()).isEqualTo(attempt.transcript());
    assertThat(queuedForCalibration(attempt)).isZero();
    assertThat(outboxCount("SCORE_CALCULATED", attempt)).isZero();
    assertThat(publishedCount(attempt)).isZero();
  }

  @Test
  void aRetryWithAValidCalibrationIsScoredAsBefore() {
    UUID challengeId = UUID.randomUUID();
    seedAssignedCalibration(challengeId);
    ClosedAttempt attempt = deferredAttempt(challengeId);
    evaluatorUpAndDue(attempt);

    worker.retryDue();

    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state())
        .isEqualTo("COMPLETED");
    assertThat(outboxCount("SCORE_CALCULATED", attempt)).isEqualTo(1);
    assertThat(publishedCount(attempt)).isEqualTo(1);
    assertThat(queuedForCalibration(attempt)).isZero();
  }

  /** Difiere el intento en su primera pasada, con el evaluador caído. */
  private ClosedAttempt deferredAttempt(UUID challengeId) {
    jdbc.update("UPDATE llm.function_model_config SET enabled = false WHERE function = 'evaluator'");
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "el alumno pregunta por recursion");
    UUID course = UUID.randomUUID();
    ownCourse(course);
    ClosedAttempt attempt =
        new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), challengeId, transcript);
    EvaluationOutcome first =
        evaluation.evaluate(attempt);
    assertThat(first).isEqualTo(EvaluationOutcome.DEFERRED);
    return attempt;
  }

  private void evaluatorUpAndDue(ClosedAttempt attempt) {
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET next_retry_at = now() - interval '1 second',"
            + " next_attempt_at = now() - interval '1 second'"
            + " WHERE attempt_id = ?",
        attempt.attemptId());
  }

  private int outboxCount(String eventType, ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.event_outbox WHERE event_type = ? AND message_key = ?",
        Integer.class,
        eventType,
        attempt.attemptId().toString());
  }

  private int publishedCount(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
        Integer.class,
        attempt.attemptId());
  }

  private int queuedForCalibration(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.pending_evaluations WHERE attempt_id = ?",
        Integer.class,
        attempt.attemptId());
  }

  /** Asigna al desafío una corrida PASSED activa; devuelve el curso. */
  private UUID seedAssignedCalibration(UUID challengeId) {
    UUID courseId = UUID.randomUUID();
    ownCourse(courseId);
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "retry-gate-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version,"
            + " provider_key) values (?, ?, 'retry-gate-model', 'v1', 'fake')",
        depId, adapterId);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "retry-gate-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Retry gate rubric");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "retry-gate-golden-" + goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state,"
            + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?,now())",
        goldenId, goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,'PASSED','MANUAL',?,now())",
        runId, courseId, rubricId, goldenId, depId, TEACHER);
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id) values (?,?,?)",
        courseId, runId, TEACHER);
    jdbc.update(
        "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
            + " calibration_run_id) values (?,?,?)",
        challengeId, courseId, runId);
    return courseId;
  }
}
