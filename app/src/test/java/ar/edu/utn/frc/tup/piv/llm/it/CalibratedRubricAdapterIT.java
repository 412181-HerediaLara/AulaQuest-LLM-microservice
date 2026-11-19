package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibratedRubricAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La rúbrica de la calibración vigente contra las tablas reales (V2): primero
 * la asignada al desafío, después la activa del curso, solo si está aprobada. */
class CalibratedRubricAdapterIT extends AbstractIntegrationIT {

  @Autowired
  private CalibratedRubricAdapter adapter;

  @Test
  void theChallengeAssignmentWinsOverTheCourseActiveCalibration() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = calibrationRun(course, "PASSED");
    Run challengeRun = calibrationRun(course, "PASSED");
    activate(course, courseRun.id());
    assign(challenge, course, challengeRun.id());

    assertThat(rubricOf(challenge, course)).contains(challengeRun.rubric());
    assertThat(rubricOf(UUID.randomUUID(), course)).contains(courseRun.rubric());
    assertThat(rubricOf(null, course)).contains(courseRun.rubric());
  }

  @Test
  void aCourseWithoutAnyCalibrationHasNoRubric() {
    assertThat(rubricOf(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
    assertThat(rubricOf(null, UUID.randomUUID())).isEmpty();
  }

  @Test
  void anAssignmentThatIsNotPassedAndNotFrozenFallsBackToTheCourseCalibration() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = calibrationRun(course, "PASSED");
    activate(course, courseRun.id());
    assign(challenge, course, calibrationRun(course, "FAILED").id());

    assertThat(rubricOf(challenge, course)).contains(courseRun.rubric());

    UUID otherCourse = UUID.randomUUID();
    activate(otherCourse, calibrationRun(otherCourse, "RUNNING").id());
    assertThat(rubricOf(null, otherCourse)).isEmpty();
  }

  @Test
  void theGoverningRunCarriesTheEvaluationProfileItWasCertifiedWith() throws Exception {
    UUID course = UUID.randomUUID();
    Run run = calibrationRun(course, "PASSED");
    activate(course, run.id());
    var profile = new EvaluationProfile("none", 4096, java.time.Duration.ofSeconds(90), true, 7L,
        new StagedScoringRule(2, 5, 10, 20, 15));
    setInferencePolicy(run, Map.of("profile", profile.toAuditMap(), "seed", 7));

    assertThat(adapter.governingOf(null, course).orElseThrow().profile()).isEqualTo(profile);
  }

  @Test
  void aRunFromBeforeTheProfileHasNoProfileSoTheEvaluatorAppliesTheLegacyOne() throws Exception {
    UUID course = UUID.randomUUID();
    Run run = calibrationRun(course, "PASSED");
    activate(course, run.id());
    setInferencePolicy(run, Map.of("temperature", 0, "seed", 7));

    assertThat(adapter.governingOf(null, course).orElseThrow().profile()).isNull();
    assertThat(adapter.governingOf(null, course).orElseThrow().calibrationRunId()).isEqualTo(run.id());
  }

  @Test
  void aProfileThatCannotBeReadIsTreatedAsMissingInsteadOfBlockingTheEvaluation() throws Exception {
    UUID course = UUID.randomUUID();
    Run run = calibrationRun(course, "PASSED");
    activate(course, run.id());
    setInferencePolicy(run, Map.of("profile", Map.of("version", "v99")));

    assertThat(adapter.governingOf(null, course).orElseThrow().profile()).isNull();
  }

  private void setInferencePolicy(Run run, Map<String, Object> policy) throws Exception {
    jdbc.update("update llm.calibration_runs set inference_policy = cast(? as jsonb) where id = ?",
        json.writeValueAsString(policy), run.id());
  }

  private java.util.Optional<UUID> rubricOf(UUID challenge, UUID course) {
    return adapter.governingOf(challenge, course)
        .map(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort.GoverningCalibration::rubricVersionId);
  }

  private void activate(UUID course, UUID run) {
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id) values (?,?,?)",
        course,
        run,
        TEACHER);
  }

  private void assign(UUID challenge, UUID course, UUID run) {
    jdbc.update(
        "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
            + " calibration_run_id) values (?,?,?)",
        challenge,
        course,
        run);
  }

  private Run calibrationRun(UUID course, String state) {
    UUID rubric = rubricVersion(course);
    UUID golden = goldenSetVersion(course);
    UUID run = UUID.randomUUID();
    boolean terminal = "PASSED".equals(state) || "FAILED".equals(state);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,cast(? as llm.calibration_state), 'MANUAL', ?, "
            + (terminal ? "now()" : "null") + ")",
        run,
        course,
        rubric,
        golden,
        fakeDeployment("evaluator"),
        state,
        TEACHER);
    return new Run(run, rubric);
  }

  private UUID rubricVersion(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
            + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        family,
        course,
        "RF-" + family,
        TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id,"
            + " published_at, name) values (?,?,1,'PUBLISHED',?, now(), ?)",
        version,
        family,
        TEACHER,
        "R-" + version);
    return version;
  }

  private UUID goldenSetVersion(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
            + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        family,
        course,
        "GF-" + family,
        TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
            + " published_at) values (?,?,1,'PUBLISHED',?, now())",
        version,
        family,
        TEACHER);
    return version;
  }

  /** @param id corrida de calibración
   * @param rubric versión de rúbrica de la corrida */
  private record Run(UUID id, UUID rubric) { }
}
