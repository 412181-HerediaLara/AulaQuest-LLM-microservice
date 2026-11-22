package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.TeacherEvaluationQueryAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort.Criteria;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/** Compuerta de calibración (decisión 8) de punta a punta contra la base real:
 * el intento de un curso sin calibración espera con su transcripción, se evalúa
 * con la calibración cuando el curso se calibra, se evalúa "sin calibrar" si
 * vence la espera y, con la compuerta apagada, todo sigue como antes. */
class CalibrationGateEndToEndIT extends AbstractIntegrationIT {
  private static final String WAITING = EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT;

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private DeferredEvaluationRetryWorker worker;
  @Autowired private DeferredEvaluationRepository deferred;
  @Autowired private CalibrationGate gate;
  @Autowired private TeacherEvaluationQueryAdapter teacherQuery;

  @BeforeEach
  void cleanStateAndTurnTheGateOn() {
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
    ReflectionTestUtils.setField(gate, "everywhere", true);
  }

  @AfterEach
  void turnTheGateOff() {
    ReflectionTestUtils.setField(gate, "everywhere", false);
  }

  @Test
  void anAttemptOfAnUncalibratedCourseWaitsWithItsTranscriptAndIsNotEvaluated() {
    ClosedAttempt attempt = attempt(UUID.randomUUID());

    assertThat(evaluation.evaluate(attempt)).isEqualTo(EvaluationOutcome.CALIBRATION_PENDING);
    worker.retryDue();

    var row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("DEFERRED");
    assertThat(row.lastReason()).isEqualTo(WAITING);
    assertThat(row.attempt().transcript()).isEqualTo(attempt.transcript());
    assertThat(published(attempt)).isZero();
    assertThat(outbox("SCORE_CALCULATED", attempt)).isZero();
    assertThat(outbox("SCORE_DEFERRED", attempt)).as("esperar calibración no es una caída").isZero();
  }

  @Test
  void whenTheCourseGetsCalibratedTheWaitingAttemptIsEvaluatedWithThatCalibration() {
    UUID challenge = UUID.randomUUID();
    ClosedAttempt attempt = attempt(challenge);
    evaluation.evaluate(attempt);
    worker.retryDue();
    assertThat(published(attempt)).isZero();

    UUID runId = calibrate(attempt.courseCohortId(), challenge);
    worker.retryDue();

    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state()).isEqualTo("COMPLETED");
    assertThat(published(attempt)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT calibration_run_id FROM llm.published_evaluations WHERE attempt_id = ?",
                UUID.class,
                attempt.attemptId()))
        .as("la evaluó la calibración vigente del curso")
        .isEqualTo(runId);
    assertThat(outbox("SCORE_CALCULATED", attempt)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT (payload->'uncalibrated') IS NOT NULL FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED'"
                    + " AND message_key = ?",
                Boolean.class,
                attempt.attemptId().toString()))
        .isFalse();
  }

  @Test
  void anAttemptThatWaitedPastTheLimitIsEvaluatedUncalibratedAndTheTeacherSeesIt() {
    ClosedAttempt attempt = attempt(UUID.randomUUID());
    evaluation.evaluate(attempt);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET created_at = now() - interval '21 hours' WHERE attempt_id = ?",
        attempt.attemptId());

    worker.retryDue();

    assertThat(published(attempt)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT calibration_run_id FROM llm.published_evaluations WHERE attempt_id = ?",
                UUID.class,
                attempt.attemptId()))
        .as("con la rúbrica vigente, sin calibración")
        .isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT (payload->>'uncalibrated')::boolean FROM llm.event_outbox"
                    + " WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?",
                Boolean.class,
                attempt.attemptId().toString()))
        .isTrue();
    var rows = teacherQuery.list(attempt.courseCohortId(), new Criteria(null, null, null), 0, 10);
    assertThat(rows.items()).singleElement().satisfies(
        row -> assertThat(row.outcome().uncalibrated()).isTrue());
    var detail = teacherQuery.detail(attempt.courseCohortId(), attempt.attemptId(), 0, 10).orElseThrow();
    assertThat(detail.outcome().uncalibrated()).as("el detalle también lo dice").isTrue();
  }

  @Test
  void anAttemptThatHasNotWaitedEnoughKeepsWaiting() {
    ClosedAttempt attempt = attempt(UUID.randomUUID());
    evaluation.evaluate(attempt);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET created_at = now() - interval '19 hours' WHERE attempt_id = ?",
        attempt.attemptId());

    worker.retryDue();

    assertThat(published(attempt)).isZero();
    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().lastReason()).isEqualTo(WAITING);
  }

  @Test
  void withTheGateOffAnUncalibratedCourseIsEvaluatedAsBefore() {
    ReflectionTestUtils.setField(gate, "everywhere", false);
    ClosedAttempt attempt = attempt(UUID.randomUUID());

    assertThat(evaluation.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    assertThat(published(attempt)).isEqualTo(1);
    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().lastReason())
        .as("nunca esperó calibración")
        .isNotEqualTo(WAITING);
    assertThat(
            jdbc.queryForObject(
                "SELECT (payload->'uncalibrated') IS NOT NULL FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED'"
                    + " AND message_key = ?",
                Boolean.class,
                attempt.attemptId().toString()))
        .as("el contrato no cambia con la compuerta apagada")
        .isFalse();
  }

  private ClosedAttempt attempt(UUID challengeId) {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "el alumno pregunta por recursion");
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), challengeId, transcript);
  }

  private int published(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?", Integer.class, attempt.attemptId());
  }

  private int outbox(String eventType, ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.event_outbox WHERE event_type = ? AND message_key = ?",
        Integer.class,
        eventType,
        attempt.attemptId().toString());
  }

  /** Deja al curso con una corrida PASSED activa y asignada al desafío; devuelve la corrida. */
  // El intento responde con el despliegue que certificó la corrida y nunca con el asignado a la
  // función: por eso la corrida certifica un despliegue operable (modelo que el proveedor fake sabe
  // contestar y credencial activa).
  private UUID calibrate(UUID courseId, UUID challengeId) {
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "gate-e2e-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, credential_id, model_id, model_version,"
            + " provider_key) values (?, ?, ?, 'fake-evaluator-v1', 'v1', 'fake')",
        depId, adapterId, FAKE_CREDENTIAL);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "gate-e2e-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Gate e2e rubric");
    jdbc.update(
        "insert into llm.rubric_dimension_v2 (rubric_version_id, dimension_key, label, criterion,"
            + " anchors, weight) select ?, dimension_key, label, criterion, anchors, weight from"
            + " llm.rubric_dimension_v2 where rubric_version_id = ?::uuid",
        rubricId,
        "10000000-0000-0000-0000-000000000002");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "gate-e2e-golden-" + goldenFamilyId, TEACHER);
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
    return runId;
  }
}
