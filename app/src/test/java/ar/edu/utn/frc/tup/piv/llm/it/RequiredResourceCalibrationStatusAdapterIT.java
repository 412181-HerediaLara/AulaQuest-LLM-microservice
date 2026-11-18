package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RequiredResourceCalibrationStatusAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ListRequiredResourcesUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration of the real {@code contractState} mapping against the calibration
 * tables owned by llm-service (V2): a run in each database state resolves to the
 * Fase 6 contract state exposed by the required-resource projection. */
class RequiredResourceCalibrationStatusAdapterIT extends AbstractIntegrationIT {

  @Autowired
  private RequiredResourceCalibrationStatusAdapter adapter;

  @Test
  void passedRunMapsCourseAndResourceToActive() {
    UUID course = UUID.randomUUID();
    UUID run = calibrationRun(course, "PASSED");
    activate(course, run);

    var courseStatus = adapter.courseStatus(course).orElseThrow();
    assertThat(courseStatus.state()).isEqualTo("ACTIVE");
    assertThat(courseStatus.calibrationId()).isEqualTo(run);

    var resourceStatus = adapter.status(courseResource(course)).orElseThrow();
    assertThat(resourceStatus.state()).isEqualTo("ACTIVE");
    assertThat(resourceStatus.calibrationId()).isEqualTo(run);
  }

  @Test
  void queuedAndRunningRunsMapToRunning() {
    UUID queuedCourse = UUID.randomUUID();
    UUID queuedRun = calibrationRun(queuedCourse, "QUEUED");
    activate(queuedCourse, queuedRun);
    assertThat(adapter.courseStatus(queuedCourse).orElseThrow().state()).isEqualTo("RUNNING");

    UUID runningCourse = UUID.randomUUID();
    UUID runningRun = calibrationRun(runningCourse, "RUNNING");
    activate(runningCourse, runningRun);
    var running = adapter.courseStatus(runningCourse).orElseThrow();
    assertThat(running.state()).isEqualTo("RUNNING");
    assertThat(running.calibrationId()).isEqualTo(runningRun);
  }

  @Test
  void failedAndCancelledRunsMapToFailed() {
    UUID failedCourse = UUID.randomUUID();
    UUID failedRun = calibrationRun(failedCourse, "FAILED");
    activate(failedCourse, failedRun);
    assertThat(adapter.courseStatus(failedCourse).orElseThrow().state()).isEqualTo("FAILED");

    UUID cancelledCourse = UUID.randomUUID();
    UUID cancelledRun = calibrationRun(cancelledCourse, "CANCELLED");
    activate(cancelledCourse, cancelledRun);
    var cancelled = adapter.courseStatus(cancelledCourse).orElseThrow();
    assertThat(cancelled.state()).isEqualTo("FAILED");
    assertThat(cancelled.calibrationId()).isEqualTo(cancelledRun);
  }

  @Test
  void courseWithoutActiveCalibrationIsEmpty() {
    UUID course = UUID.randomUUID();
    // A run exists but is not the active calibration of the course.
    calibrationRun(course, "PASSED");

    assertThat(adapter.courseStatus(course)).isEmpty();
    assertThat(adapter.status(courseResource(course))).isEmpty();
  }

  @Test
  void challengeAssignmentMapsContractStateFromItsRun() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = calibrationRun(course, "PASSED");
    jdbc.update(
        "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
            + " calibration_run_id) values (?,?,?)",
        challenge,
        course,
        run);

    var challengeStatus = adapter.challengeStatus(challenge, course).orElseThrow();
    assertThat(challengeStatus.state()).isEqualTo("ACTIVE");
    assertThat(challengeStatus.calibrationId()).isEqualTo(run);

    var resourceStatus = adapter.status(challengeResource(challenge, course)).orElseThrow();
    assertThat(resourceStatus.state()).isEqualTo("ACTIVE");
    assertThat(resourceStatus.calibrationId()).isEqualTo(run);
  }

  @Test
  void challengeWithoutAssignmentIsEmpty() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();

    assertThat(adapter.challengeStatus(challenge, course)).isEmpty();
    assertThat(adapter.status(challengeResource(challenge, course))).isEmpty();
  }

  @Test
  void challengeWithoutAssignmentInheritsTheActiveCourseRun() {
    UUID course = UUID.randomUUID();
    UUID run = calibrationRun(course, "PASSED");
    activate(course, run);

    var status = adapter.challengeStatus(UUID.randomUUID(), course).orElseThrow();
    assertThat(status.state()).isEqualTo("ACTIVE");
    assertThat(status.calibrationId()).isEqualTo(run);
  }

  @Test
  void ownPassedRunWinsOverTheActiveCourseRun() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    activate(course, calibrationRun(course, "RUNNING"));
    UUID own = calibrationRun(course, "PASSED");
    assign(challenge, course, own, false);

    var status = adapter.challengeStatus(challenge, course).orElseThrow();
    assertThat(status.state()).isEqualTo("ACTIVE");
    assertThat(status.calibrationId()).isEqualTo(own);
  }

  @Test
  void expiredUnfrozenOwnRunFallsBackToTheCourseRun() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrationRun(course, "PASSED");
    activate(course, courseRun);
    assign(challenge, course, calibrationRun(course, "EXPIRED"), false);

    var status = adapter.challengeStatus(challenge, course).orElseThrow();
    assertThat(status.state()).isEqualTo("ACTIVE");
    assertThat(status.calibrationId()).isEqualTo(courseRun);
  }

  @Test
  void expiredFrozenOwnRunCountsAsCurrentForTheChallenge() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    activate(course, calibrationRun(course, "PASSED"));
    UUID own = calibrationRun(course, "EXPIRED");
    assign(challenge, course, own, true);

    var status = adapter.challengeStatus(challenge, course).orElseThrow();
    assertThat(status.state()).isEqualTo("ACTIVE");
    assertThat(status.calibrationId()).isEqualTo(own);
  }

  @Test
  void expiredFrozenRunMakesTheChallengeExistInTheResourceList() {
    UUID course = UUID.randomUUID();
    UUID frozenChallenge = UUID.randomUUID();
    UUID unfrozenChallenge = UUID.randomUUID();
    assign(frozenChallenge, course, calibrationRun(course, "EXPIRED"), true);
    assign(unfrozenChallenge, course, calibrationRun(course, "EXPIRED"), false);
    var registry = new RequiredResourceTestSupport.InMemoryRegistry();
    registry.upsert(challengeResource(frozenChallenge, course));
    registry.upsert(challengeResource(unfrozenChallenge, course));
    var useCase = new ListRequiredResourcesUseCase(registry, adapter);

    var exists = useCase.execute(course, ListRequiredResourcesUseCase.Filter.EXISTS).challenges();
    assertThat(exists).extracting(ListRequiredResourcesUseCase.ResourceView::resourceId)
        .containsExactly(frozenChallenge);
    assertThat(exists.get(0).calibrationState()).isEqualTo("ACTIVE");
    assertThat(useCase.execute(course, ListRequiredResourcesUseCase.Filter.MISSING).challenges())
        .extracting(ListRequiredResourcesUseCase.ResourceView::resourceId)
        .containsExactly(unfrozenChallenge);
  }

  @Test
  void expiredUnfrozenOwnRunWithoutCourseRunIsEmpty() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    assign(challenge, course, calibrationRun(course, "EXPIRED"), false);

    assertThat(adapter.challengeStatus(challenge, course)).isEmpty();
  }

  @Test
  void calibrationPortExposesTheSameMappingThroughItsInterface() {
    RequiredResourceCalibrationPort port = adapter;
    UUID course = UUID.randomUUID();
    UUID run = calibrationRun(course, "PASSED");
    activate(course, run);

    assertThat(port.courseStatus(course).orElseThrow().state()).isEqualTo("ACTIVE");
  }

  private RequiredResource courseResource(UUID course) {
    return new RequiredResource(
        UUID.randomUUID(),
        RequiredResource.ResourceType.COURSE,
        course,
        course,
        true,
        true,
        1L,
        UUID.randomUUID(),
        java.time.Instant.now(),
        java.time.Instant.now(),
        null,
        null);
  }

  private RequiredResource challengeResource(UUID challenge, UUID course) {
    return new RequiredResource(
        UUID.randomUUID(),
        RequiredResource.ResourceType.CHALLENGE,
        challenge,
        course,
        true,
        true,
        1L,
        UUID.randomUUID(),
        java.time.Instant.now(),
        java.time.Instant.now(),
        null,
        null);
  }

  private void assign(UUID challenge, UUID course, UUID run, boolean frozen) {
    jdbc.update(
        "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
            + " calibration_run_id, first_attempt_id, locked_at) values (?,?,?,"
            + (frozen ? "gen_random_uuid(), now()" : "null, null") + ")",
        challenge,
        course,
        run);
  }

  private void activate(UUID course, UUID run) {
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id) values (?,?,?)",
        course,
        run,
        TEACHER);
  }

  private UUID calibrationRun(UUID course, String state) {
    UUID rubric = rubricVersion(course);
    UUID golden = goldenSetVersion(course);
    UUID run = UUID.randomUUID();
    boolean terminal = "PASSED".equals(state) || "FAILED".equals(state)
        || "CANCELLED".equals(state) || "EXPIRED".equals(state);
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
    return run;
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
}
