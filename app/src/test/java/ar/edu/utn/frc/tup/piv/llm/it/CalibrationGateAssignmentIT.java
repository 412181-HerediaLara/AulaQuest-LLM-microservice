package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.CalibrationWorkflowStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La compuerta de calibración contra Postgres real: un desafío sin asignación nunca se pierde
 * en silencio ni se evalúa, y un encolado repetido no duplica. */
class CalibrationGateAssignmentIT extends AbstractIntegrationIT {

  @Autowired private CalibrationWorkflowStore store;

  private final UUID challengeId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();

  private EvaluationAvailabilityService gate() {
    return new EvaluationAvailabilityService(store, true);
  }

  @Test
  void aChallengeWithoutAssignedCalibrationFailsAndQueuesNothing() {
    assertThatThrownBy(() -> gate().queueWhenUnavailable(attemptId, challengeId, UUID.randomUUID()))
        .isInstanceOf(CalibrationNotAssignedException.class);

    assertThat(queuedRows()).isZero();
  }

  @Test
  void anAssignedChallengeWithoutAnActiveCalibrationQueuesTheAttemptOnlyOnce() {
    UUID courseId = seedAssignedCalibration();
    jdbc.update("delete from llm.active_calibrations where course_id = ?", courseId);

    boolean first = gate().queueWhenUnavailable(attemptId, challengeId, UUID.randomUUID());
    boolean again = gate().queueWhenUnavailable(attemptId, challengeId, UUID.randomUUID());

    assertThat(first).isTrue();
    assertThat(again).isTrue();
    assertThat(queuedRows()).isEqualTo(1);
  }

  @Test
  void anAssignedChallengeWithAValidCalibrationIsNotQueued() {
    seedAssignedCalibration();

    boolean queued = gate().queueWhenUnavailable(attemptId, challengeId, UUID.randomUUID());

    assertThat(queued).isFalse();
    assertThat(queuedRows()).isZero();
  }

  private Integer queuedRows() {
    return jdbc.queryForObject(
        "select count(*) from llm.pending_evaluations where attempt_id = ?",
        Integer.class,
        attemptId);
  }

  /** Asigna al desafío una corrida PASSED activa; devuelve el curso. */
  private UUID seedAssignedCalibration() {
    UUID courseId = UUID.randomUUID();
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "gate-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version,"
            + " provider_key) values (?, ?, 'gate-model', 'v1', 'fake')",
        depId, adapterId);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "gate-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Gate rubric");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "gate-golden-" + goldenFamilyId, TEACHER);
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
