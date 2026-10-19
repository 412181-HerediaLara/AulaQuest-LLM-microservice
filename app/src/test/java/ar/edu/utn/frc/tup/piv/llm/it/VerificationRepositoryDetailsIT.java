package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcVerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository.DeploymentSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository.ResultClassification;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository.VerificationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.Identity;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.Origin;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.RequestOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.Status;
import ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * IT de las lecturas de detalle de {@link JdbcVerificationRepository} (V111): política con su
 * metadata administrativa, activación vigente de la cohorte y ventana con su intento y resultado.
 * Las ventanas se crean ya terminales para que ningún worker manual de otro IT las reclame.
 */
class VerificationRepositoryDetailsIT extends AbstractIntegrationIT {

  @Autowired JdbcVerificationRepository repository;

  private final UUID course = UUID.randomUUID();

  @Test
  void policyDetailsKeepTheAdministrativeActorAcrossUpdates() {
    Instant due = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
    VerificationPolicy policy =
        new VerificationPolicy(course, true, Duration.ofHours(6), due, null);

    assertThatThrownBy(() -> repository.savePolicy(policy))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("new policy");
    assertThatThrownBy(() -> repository.savePolicy(policy, null))
        .isInstanceOf(IllegalArgumentException.class);
    repository.savePolicy(policy, TEACHER);
    VerificationPolicy disabled = repository.savePolicy(
        new VerificationPolicy(course, false, Duration.ofHours(12), null, due));

    assertThat(disabled.enabled()).isFalse();
    assertThat(disabled.interval()).isEqualTo(Duration.ofHours(12));
    assertThat(repository.findPolicyDetails(course)).hasValueSatisfying(details -> {
      assertThat(details.policyId()).isNotNull();
      assertThat(details.updatedByUserId()).isEqualTo(TEACHER);
      assertThat(details.updatedAt()).isNotNull();
      assertThat(details.policy().lastRunAt()).isEqualTo(due);
      assertThat(details.policy().nextDueAt()).isNull();
    });
    assertThat(repository.findPolicyDetails(UUID.randomUUID())).isEmpty();
  }

  @Test
  void resolvesTheActiveActivationInBothDirections() {
    UUID run = calibrationRun();
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id,"
        + " activated_by_user_id) values (?,?,?)", course, run, TEACHER);

    assertThat(repository.findActiveActivation(course)).hasValueSatisfying(active -> {
      assertThat(active.activationId()).isEqualTo(run);
      assertThat(active.deploymentId()).isEqualTo(fakeDeployment("evaluator"));
    });
    assertThat(repository.findActiveActivation(UUID.randomUUID())).isEmpty();
    assertThat(repository.findActiveCourseForActivation(run)).contains(course);
    assertThat(repository.findActiveCourseForActivation(UUID.randomUUID())).isEmpty();
  }

  @Test
  void verificationDetailsJoinTheAttemptAndTheOptionalResult() {
    UUID activation = UUID.randomUUID();
    Instant requested = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
    CalibrationVerification pending = repository.saveWindow(window(activation, "w-pending",
        new RequestOrigin(Origin.MANUAL, TEACHER, "Cambio de proveedor"), requested));
    jdbc.update("update llm.calibration_verification_windows set state='CANCELLED'"
        + " where verification_id=?", pending.verificationId());
    CalibrationVerification observed = repository.saveWindow(window(activation, "w-observed",
        new RequestOrigin(Origin.SCHEDULED, null, null), requested.plusSeconds(60)));
    jdbc.update("update llm.calibration_verification_windows set state='RUNNING',"
        + " attempt_count=1, started_at=now() where verification_id=?", observed.verificationId());
    Instant observedAt = requested.plusSeconds(90);
    CalibrationVerification failed = repository.saveWindow(window(activation, "w-failed",
        new RequestOrigin(Origin.SCHEDULED, null, null), requested.plusSeconds(120)));
    jdbc.update("update llm.calibration_verification_windows set state='RUNNING',"
        + " attempt_count=2 where verification_id=?", failed.verificationId());

    repository.complete(transition(observed, Status.PASSED), new VerificationResult(null,
        new DeploymentSnapshot("fp-1", "fake", "fake-evaluator-v1", "v1"),
        new ResultClassification("PASSED", "VALID", "AVAILABLE", null), observedAt),
        observedAt, null, null);
    repository.complete(transition(failed, Status.FAILED_OPERATIONAL), new VerificationResult(null,
        null, new ResultClassification("FAILED_OPERATIONAL", "VERIFICATION_PENDING",
            "UNAVAILABLE", "PROVIDER_TIMEOUT"), observedAt),
        observedAt, observedAt.plusSeconds(300), "PROVIDER_TIMEOUT");

    assertThat(repository.findVerificationDetails(course, pending.verificationId()))
        .hasValueSatisfying(details -> {
          assertThat(details.window().state()).isEqualTo(Status.CANCELLED);
          assertThat(details.window().reason()).isEqualTo("Cambio de proveedor");
          assertThat(details.attempt().count()).isZero();
          assertThat(details.result()).isNull();
        });
    assertThat(repository.findVerificationDetails(course, observed.verificationId()))
        .hasValueSatisfying(details -> {
          assertThat(details.window().state()).isEqualTo(Status.PASSED);
          assertThat(details.attempt().count()).isEqualTo(1);
          assertThat(details.attempt().finishedAt()).isEqualTo(observedAt);
          assertThat(details.result().deployment().model()).isEqualTo("fake-evaluator-v1");
          assertThat(details.result().classification().calibrationValidity()).isEqualTo("VALID");
          assertThat(details.result().observedAt()).isEqualTo(observedAt);
        });
    assertThat(repository.findVerificationDetails(course, failed.verificationId()))
        .hasValueSatisfying(details -> {
          assertThat(details.result().deployment()).isNull();
          assertThat(details.result().classification().safeReasonCode())
              .isEqualTo("PROVIDER_TIMEOUT");
          assertThat(details.attempt().nextRetryAt()).isEqualTo(observedAt.plusSeconds(300));
          assertThat(details.attempt().lastErrorCode()).isEqualTo("PROVIDER_TIMEOUT");
        });
    assertThat(repository.findVerificationDetails(UUID.randomUUID(), observed.verificationId()))
        .isEmpty();
    assertThat(repository.findWindows(course)).extracting(CalibrationVerification::windowKey)
        .containsExactly("w-failed", "w-observed", "w-pending");
    assertThat(repository.findWindows(UUID.randomUUID())).isEmpty();
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.calibration_verification_results where course_cohort_id=?", course);
    jdbc.update("delete from llm.calibration_verification_windows where course_cohort_id=?", course);
    jdbc.update("delete from llm.active_calibrations where course_id=?", course);
    jdbc.update("delete from llm.verification_policies where course_cohort_id=?", course);
    // `calibrationRun` inserta la corrida; se borra para no dejar filas huérfanas en el Postgres
    // compartido entre clases de IT. Sus rubric/golden set quedan: el trigger
    // prevent_published_version_mutation (V2:204) hace inmutables las versiones publicadas.
    jdbc.update("delete from llm.calibration_runs where course_id=?", course);
  }

  private CalibrationVerification window(UUID activation, String key, RequestOrigin origin,
      Instant requestedAt) {
    return new CalibrationVerification(
        new Identity(UUID.randomUUID(), course, activation, fakeDeployment("evaluator"), key),
        origin, Status.QUEUED, requestedAt);
  }

  private static CalibrationVerification transition(CalibrationVerification window, Status target) {
    return new CalibrationVerification(window.identity(), window.request(), target,
        window.requestedAt());
  }

  private UUID calibrationRun() {
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id)"
        + " values (?, 'COURSE', ?, ?, ?)", rubricFamily, course, "RF-" + rubricFamily, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
        + " created_by_user_id, published_at, name) values (?,?,1,'PUBLISHED',?, now(), ?)",
        rubric, rubricFamily, TEACHER, "R-" + rubric);
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name,"
        + " created_by_user_id) values (?, 'COURSE', ?, ?, ?)",
        goldenFamily, course, "GF-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state,"
        + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?, now())",
        golden, goldenFamily, TEACHER);
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id,"
        + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
        + " finished_at) values (?,?,?,?,?,cast('PASSED' as llm.calibration_state), 'MANUAL', ?,"
        + " now())", run, course, rubric, golden, fakeDeployment("evaluator"), TEACHER);
    return run;
  }
}
