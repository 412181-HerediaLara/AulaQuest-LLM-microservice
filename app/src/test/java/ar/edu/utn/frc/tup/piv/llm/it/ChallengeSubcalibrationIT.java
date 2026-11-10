package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeSubcalibrationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.CalibrationWorkflowStore;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Calibración propia de un desafío contra Postgres real: rige solo para ese desafío, la compuerta la
 * acepta, recalibrar el curso no la pisa y volver a heredar deja la del curso (D-07 a D-11). */
class ChallengeSubcalibrationIT extends AbstractIntegrationIT {
  @Autowired private ChallengeSubcalibrationRepository subcalibrations;
  @Autowired private ChallengeCalibrationAssignmentRepository assignments;
  @Autowired private CalibrationWorkflowStore gate;

  private final UUID course = UUID.randomUUID();
  private final UUID own = UUID.randomUUID();
  private final UUID other = UUID.randomUUID();
  private UUID rubric;
  private UUID golden;
  private UUID deployment;
  private UUID courseRun;
  private UUID overlay;

  @BeforeEach
  void seed() {
    UUID adapter = UUID.randomUUID();
    deployment = UUID.randomUUID();
    rubric = UUID.randomUUID();
    golden = UUID.randomUUID();
    UUID rubricFamily = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapter, "sub-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key)"
        + " values (?, ?, 'sub-model', 'v1', 'fake')", deployment, adapter);
    jdbc.update("insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id) values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamily, "sub-rubric-" + rubricFamily, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, name,"
        + " published_at) values (?,?,1,'PUBLISHED',?,?,now())", rubric, rubricFamily, TEACHER, "Sub rubric");
    jdbc.update("insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, "sub-golden-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?,?,1,'PUBLISHED',?,now())", golden, goldenFamily, TEACHER);
    courseRun = passedRun();
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?,?,?)", course, courseRun, TEACHER);
    // Los dos desafíos heredan la calibración del curso al habilitarse.
    assignments.assignActive(own, course);
    assignments.assignActive(other, course);
    UUID baseline = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_course_baselines (baseline_id, course_id, calibration_run_id,"
        + " rubric_version_id, golden_set_version_id, snapshot, created_by_user_id)"
        + " values (?,?,?,?,?,'{}'::jsonb,?)", baseline, course, courseRun, rubric, golden, TEACHER);
    overlay = UUID.randomUUID();
    jdbc.update("insert into llm.challenge_calibration_overlays (overlay_id, course_id, challenge_id, baseline_id,"
        + " golden_set_version_id, created_by_user_id, updated_by_user_id) values (?,?,?,?,?,?,?)",
        overlay, course, own, baseline, golden, TEACHER, TEACHER);
  }

  private UUID passedRun() {
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " values (?,?,?,?,?,'PASSED','MANUAL',?,now())", run, course, rubric, golden, deployment, TEACHER);
    return run;
  }

  private UUID ownRunActivated() {
    UUID run = passedRun();
    subcalibrations.markChallengeScope(run);
    subcalibrations.recordRun(course, own, overlay, run, TEACHER);
    assertThat(subcalibrations.runState(course, own, run)).contains("PASSED");
    assertThat(subcalibrations.govern(course, own, run)).isTrue();
    subcalibrations.activeSlot(course, own, run);
    return run;
  }

  @Test
  void anOwnCalibrationGovernsOnlyItsChallengeAndTheGateAcceptsIt() {
    UUID run = ownRunActivated();

    assertThat(subcalibrations.governingRun(course, own)).contains(run);
    assertThat(subcalibrations.activeRun(course, own)).contains(run);
    assertThat(subcalibrations.governingRun(course, other)).contains(courseRun);
    assertThat(gate.hasValidCalibration(own)).isTrue();
    assertThat(gate.hasValidCalibration(other)).isTrue();
    assertThat(jdbc.queryForObject("select effective_scope from llm.calibration_runs where id = ?",
        String.class, run)).isEqualTo("CHALLENGE");
    assertThat(jdbc.queryForObject("select state from llm.challenge_calibration_overlays where overlay_id = ?",
        String.class, overlay)).isEqualTo("PASSED");
  }

  @Test
  void recalibratingTheCourseDoesNotOverrideAChallengeWithItsOwnCalibration() {
    UUID run = ownRunActivated();
    UUID next = passedRun();

    int migrated = assignments.migrate(course, next, Set.of(own, other));

    assertThat(migrated).isEqualTo(1);
    assertThat(subcalibrations.governingRun(course, own)).contains(run);
    assertThat(subcalibrations.governingRun(course, other)).contains(next);
  }

  @Test
  void goingBackToInheritLeavesTheCourseCalibration() {
    ownRunActivated();

    assertThat(subcalibrations.govern(course, own, courseRun)).isTrue();
    subcalibrations.activeSlot(course, own, null);

    assertThat(subcalibrations.governingRun(course, own)).contains(courseRun);
    assertThat(subcalibrations.activeRun(course, own)).isEmpty();
    assertThat(gate.hasValidCalibration(own)).isTrue();
  }

  @Test
  void aChallengeWithGradedAttemptsKeepsItsCalibration_andARunOfAnotherChallengeIsNotItsOwn() {
    jdbc.update("update llm.challenge_calibration_assignments set first_attempt_id = ?, locked_at = now()"
        + " where challenge_id = ?", UUID.randomUUID(), own);

    assertThat(subcalibrations.govern(course, own, passedRun())).isFalse();
    assertThat(subcalibrations.governingRun(course, own)).contains(courseRun);
    assertThat(subcalibrations.runState(course, other, courseRun)).isEmpty();
    assertThat(subcalibrations.activeCourseRun(course)).contains(courseRun);
  }
}
