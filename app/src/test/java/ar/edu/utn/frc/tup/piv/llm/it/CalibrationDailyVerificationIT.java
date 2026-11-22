package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeSubcalibrationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcDeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcVerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationVerificationScheduler;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** V1 y V2 contra Postgres real: la verificación diaria cubre la calibración de curso y la de desafío, no
 * se duplica en el día y un cambio de modelo suspende cada una con su hecho en el outbox. */
class CalibrationDailyVerificationIT extends AbstractIntegrationIT {
  @Autowired private JdbcVerificationRepository repository;
  @Autowired private JdbcDeploymentVerificationPort deployments;
  @Autowired private CalibrationExpirationService expiration;
  @Autowired private CalibrationRunRepository calibrationRuns;
  @Autowired private ChallengeSubcalibrationRepository subcalibrations;

  private final UUID course = UUID.randomUUID();
  private final UUID own = UUID.randomUUID();
  private UUID rubric;
  private UUID golden;
  private UUID deployment;
  private UUID courseRun;
  private UUID draft;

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
    draft = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_drafts (draft_id, course_id, challenge_id, target_type,"
        + " created_by_user_id) values (?,?,?,'CHALLENGE',?)", draft, course, own, TEACHER);
  }

  private UUID ownRun;

  @BeforeEach
  void seedChallengeRun() {
    ownRun = passedRun();
    calibrationRuns.registerChallengeRun(ownRun, course, own, draft, TEACHER);
    subcalibrations.govern(course, own, ownRun);
    subcalibrations.activeSlot(course, own, ownRun);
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
    calibrationRuns.registerChallengeRun(run, course, own, draft, TEACHER);
    assertThat(subcalibrations.govern(course, own, run)).isTrue();
    subcalibrations.activeSlot(course, own, run);
    return run;
  }

  private CalibrationVerificationScheduler schedulerAt(Instant instant) {
    return new CalibrationVerificationScheduler(repository, Clock.fixed(instant, ZoneOffset.UTC));
  }

  private int windowsOf(UUID run) {
    return jdbc.queryForObject("select count(*) from llm.calibration_verification_windows"
        + " where activation_id = ? and origin = 'SCHEDULED'", Integer.class, run);
  }

  @Test
  void theDailyVerificationCoversTheCourseAndTheChallengeCalibrationOncePerDay() {
    Instant day = Instant.parse("2026-11-18T04:00:00Z");

    schedulerAt(day).scheduleWindows();
    schedulerAt(day.plusSeconds(3600)).scheduleWindows();

    assertThat(windowsOf(courseRun)).isEqualTo(1);
    assertThat(windowsOf(ownRun)).isEqualTo(1);
    schedulerAt(day.plusSeconds(86400)).scheduleWindows();
    assertThat(windowsOf(courseRun)).isEqualTo(2);
  }

  @Test
  void aChallengeCalibrationBaselineIsTheDeploymentItWasCertifiedWith() {
    var baseline = deployments.calibrationBaseline(course, ownRun).orElseThrow();

    assertThat(baseline.deploymentId()).isEqualTo(deployment);
    assertThat(baseline.model()).isEqualTo("sub-model");
    assertThat(deployments.calibrationBaseline(course, UUID.randomUUID())).isEmpty();
  }

  @Test
  void aModelChangeExpiresAndAnnouncesTheCourseCalibration() {
    assertThat(expiration.suspendForModelChange(courseRun)).isTrue();
    assertThat(expiration.suspendForModelChange(courseRun)).isFalse();

    assertThat(jdbc.queryForObject("select expiration_reason from llm.calibration_runs where id = ?",
        String.class, courseRun)).isEqualTo("MODEL_IDENTITY_CHANGED");
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_type = 'CALIBRATION_SUSPENDED'"
        + " and payload->>'course_id' = ? and payload->>'reason_code' = 'MODEL_IDENTITY_CHANGED'",
        Integer.class, course.toString())).isEqualTo(1);
  }

  @Test
  void aModelChangeExpiresTheChallengeCalibrationFreesItsSlotAndNamesTheChallenge() {
    assertThat(expiration.suspendForModelChange(ownRun)).isTrue();

    assertThat(jdbc.queryForObject("select state::text from llm.calibration_runs where id = ?", String.class,
        ownRun)).isEqualTo("EXPIRED");
    assertThat(jdbc.queryForObject("select active_slot from llm.challenge_subcalibration_runs"
        + " where calibration_run_id = ?", Boolean.class, ownRun)).isFalse();
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_type = 'CALIBRATION_SUSPENDED'"
        + " and payload->>'challenge_id' = ? and payload->>'activation_id' = ?"
        + " and payload->>'reason_code' = 'MODEL_IDENTITY_CHANGED'", Integer.class, own.toString(),
        ownRun.toString())).isEqualTo(1);
  }

  @Test
  void theCertifiedTeamBaselinesAreTheMembersTheCalibrationRecordedBesideA() {
    UUID memberB = UUID.randomUUID();
    UUID arbiter = UUID.randomUUID();
    jdbc.update("update llm.calibration_runs set inference_policy = cast(? as jsonb) where id = ?",
        "{\"team\":{\"complete\":true,\"missing\":[],\"doubtfulCases\":0,\"members\":{"
            + "\"b\":{\"deploymentId\":\"" + memberB + "\",\"provider\":\"openai-compatible\","
            + "\"model\":\"luna\",\"modelVersion\":\"6\",\"providerFingerprint\":\"fp-b\"},"
            + "\"arbiter\":{\"deploymentId\":\"" + arbiter + "\",\"provider\":\"openai-compatible\","
            + "\"model\":\"qwen\",\"modelVersion\":null,\"providerFingerprint\":null}}}}", courseRun);

    var baselines = deployments.certifiedTeamBaselines(course, courseRun);

    assertThat(baselines).extracting(member -> member.deploymentId()).containsExactlyInAnyOrder(memberB, arbiter);
    var b = baselines.stream().filter(member -> member.deploymentId().equals(memberB)).findFirst().orElseThrow();
    assertThat(b.model()).isEqualTo("luna");
    assertThat(b.modelVersion()).isEqualTo("6");
    assertThat(b.provider()).isEqualTo("openai-compatible");
    assertThat(b.providerFingerprint()).isEqualTo("fp-b");
  }

  @Test
  void aCalibrationWithoutTeamOrWithAnIncompleteOneCertifiesNoOtherMember() {
    assertThat(deployments.certifiedTeamBaselines(course, courseRun)).isEmpty();
    jdbc.update("update llm.calibration_runs set inference_policy = cast(? as jsonb) where id = ?",
        "{\"team\":{\"complete\":false,\"missing\":[\"EVALUATOR_B\"],\"doubtfulCases\":0}}", courseRun);

    assertThat(deployments.certifiedTeamBaselines(course, courseRun)).isEmpty();
    assertThat(deployments.certifiedTeamBaselines(UUID.randomUUID(), courseRun)).isEmpty();
  }
}
