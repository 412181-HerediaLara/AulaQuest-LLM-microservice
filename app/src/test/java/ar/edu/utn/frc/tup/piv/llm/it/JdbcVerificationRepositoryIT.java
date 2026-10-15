package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcDeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcVerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class JdbcVerificationRepositoryIT extends AbstractIntegrationIT {
  @Autowired private JdbcVerificationRepository repository;
  @Autowired private JdbcDeploymentVerificationPort deployments;

  @Test
  void storesLatestFingerprintAndCountsSuccessfulObservationsIncludingUnknownValues() {
    // Despliegue propio y exclusivo del test: el deploy fake compartido de "evaluator" acumula
    // observaciones que registran otros ITs al invocar al proveedor, y volvería no hermético el
    // conteo. Al crear su propia fila, el test sólo cuenta las observaciones que él mismo inserta.
    UUID deploymentId = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key,"
        + " adapter_version, model_id, model_version, capabilities, evaluator_state)"
        + " values (?, ?, 'fake', '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE')",
        deploymentId, FAKE_CREDENTIAL, "repos-observation-" + deploymentId);
    try {
      deployments.recordObservation(deploymentId, "fp-first");
      deployments.recordObservation(deploymentId, "  fp-second  ");
      deployments.recordObservation(deploymentId, null);

      assertThat(jdbc.queryForObject("select last_provider_fingerprint from "
          + "llm.model_deployment_fingerprint_observations where deployment_id=?", String.class,
          deploymentId)).isNull();
      assertThat(jdbc.queryForObject("select observation_count from "
          + "llm.model_deployment_fingerprint_observations where deployment_id=?", Long.class,
          deploymentId)).isEqualTo(3L);
      assertThat(jdbc.queryForObject("select last_observed_at is not null from "
          + "llm.model_deployment_fingerprint_observations where deployment_id=?", Boolean.class,
          deploymentId)).isTrue();
    } finally {
      jdbc.update("delete from llm.model_deployment_fingerprint_observations where deployment_id=?",
          deploymentId);
      jdbc.update("delete from llm.model_deployments where id=?", deploymentId);
    }
  }

  @Test
  void persistsPolicyWindowClaimLeaseResultAndAuditInPostgres() {
    UUID cohort = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    UUID verificationId = UUID.randomUUID();
    Instant now = Instant.parse("2026-01-01T00:00:00Z");
    try {
      var policy = new VerificationPolicy(cohort, true, Duration.ofMinutes(5), now, null);
      assertThat(repository.savePolicy(policy, actor)).isEqualTo(policy);
      var queued = new CalibrationVerification(new CalibrationVerification.Identity(verificationId,
          cohort, activation, UUID.randomUUID(), "window-it"),
          new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.SCHEDULED, null, null),
          CalibrationVerification.Status.QUEUED, now);
      repository.saveWindow(queued);

      var claimed = repository.claimNext("it-worker", now, Duration.ofMinutes(1)).orElseThrow();
      assertThat(claimed.state()).isEqualTo(CalibrationVerification.Status.RUNNING);
      var deployment = new JdbcVerificationRepository.DeploymentSnapshot("fp-1", "fake", "m", "v1");
      var classification = new JdbcVerificationRepository.ResultClassification("PASSED", "VALID",
          "AVAILABLE", null);
      var result = new JdbcVerificationRepository.VerificationResult(null, deployment,
          classification, now);
      repository.complete(claimed.transitionTo(CalibrationVerification.Status.PASSED), result,
          now, null, null);
      repository.auditPolicy(new JdbcVerificationRepository.PolicyAudit(cohort, actor,
          new JdbcVerificationRepository.PolicyAction("POLICY_ENABLED", false, true, null),
          new JdbcVerificationRepository.AuditContext("request-it", "00-trace"), now));

      assertThat(jdbc.queryForObject("select count(*) from llm.calibration_verification_results "
          + "where verification_id=? and provider_fingerprint='fp-1'", Integer.class, verificationId))
          .isEqualTo(1);
      assertThat(jdbc.queryForObject("select count(*) from llm.calibration_verification_audit "
          + "where course_cohort_id=? and request_id='request-it'", Integer.class, cohort)).isEqualTo(1);
    } finally {
      jdbc.update("delete from llm.calibration_verification_audit where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.calibration_verification_results where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.calibration_verification_windows where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.verification_policies where course_cohort_id=?", cohort);
    }
  }

  @Test
  void retryUpdatesTheSingleResultRowForAWindow() {
    UUID cohort = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    UUID verificationId = UUID.randomUUID();
    Instant now = Instant.parse("2026-01-01T00:00:00Z");
    var window = new CalibrationVerification(new CalibrationVerification.Identity(verificationId,
        cohort, activation, UUID.randomUUID(), "retry-it"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.QUEUED, now);
    repository.saveWindow(window);
    try {
      var firstClaim = repository.claimNext("it-worker", now, Duration.ofMinutes(1)).orElseThrow();
      var failed = new JdbcVerificationRepository.VerificationResult(null, null,
          new JdbcVerificationRepository.ResultClassification("FAILED_OPERATIONAL",
              "VERIFICATION_PENDING", "UNAVAILABLE", "PROVIDER_UNAVAILABLE"), now);
      repository.complete(firstClaim.transitionTo(CalibrationVerification.Status.FAILED_OPERATIONAL),
          failed, now, now.plusSeconds(30), "PROVIDER_UNAVAILABLE");

      jdbc.update("update llm.calibration_verification_windows set state='RUNNING', "
          + "lease_owner='it-worker', lease_until=? where verification_id=?",
          java.sql.Timestamp.from(now.plusSeconds(60)), verificationId);
      var retried = new JdbcVerificationRepository.VerificationResult(null, null,
          new JdbcVerificationRepository.ResultClassification("PASSED", "VALID", "AVAILABLE", null),
          now.plusSeconds(60));
      var completed = firstClaim.transitionTo(CalibrationVerification.Status.PASSED);
      repository.complete(completed, retried, now.plusSeconds(60), null, null);

      assertThat(jdbc.queryForObject("select count(*) from llm.calibration_verification_results "
          + "where verification_id=?", Integer.class, verificationId)).isEqualTo(1);
      assertThat(jdbc.queryForObject("select result from llm.calibration_verification_results "
          + "where verification_id=?", String.class, verificationId)).isEqualTo("PASSED");
    } finally {
      jdbc.update("delete from llm.calibration_verification_results where verification_id=?", verificationId);
      jdbc.update("delete from llm.calibration_verification_windows where verification_id=?", verificationId);
    }
  }

  @Test
  void simultaneousClaimsOnOneWindowHaveExactlyOneWinner() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    Instant now = Instant.parse("2026-01-01T00:00:00Z");
    UUID verificationId = UUID.randomUUID();
    var window = new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification(
        new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.Identity(verificationId,
            cohort, activation, UUID.randomUUID(), "concurrent-it"),
        new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.RequestOrigin(
            ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.Origin.SCHEDULED, null, null),
        ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification.Status.QUEUED, now);
    repository.saveWindow(window);
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> {
        start.await();
        return repository.claimNext("worker-a", now, Duration.ofMinutes(1));
      });
      var second = pool.submit(() -> {
        start.await();
        return repository.claimNext("worker-b", now, Duration.ofMinutes(1));
      });
      start.countDown();
      var firstClaim = first.get(5, TimeUnit.SECONDS);
      var secondClaim = second.get(5, TimeUnit.SECONDS);
      assertThat((firstClaim.isPresent() ? 1 : 0) + (secondClaim.isPresent() ? 1 : 0)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
      jdbc.update("delete from llm.calibration_verification_windows where course_cohort_id=?", cohort);
    }
  }

  @Test
  void duePolicyIsAdvancedAndMissingDeploymentMetadataIsExplicitlyEmpty() {
    UUID cohort = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    Instant now = Instant.parse("2026-01-01T00:00:00Z");
    try {
      repository.savePolicy(new VerificationPolicy(cohort, true, Duration.ofMinutes(5),
          now.minusSeconds(1), null), actor);
      assertThat(repository.scheduleDuePolicies(now)).isZero();
      assertThat(repository.findPolicy(cohort).orElseThrow().nextDueAt()).isAfter(now);
      assertThat(deployments.observe(UUID.randomUUID())).isEmpty();
      assertThat(deployments.calibrationBaseline(cohort, UUID.randomUUID())).isEmpty();
    } finally {
      jdbc.update("delete from llm.verification_policies where course_cohort_id=?", cohort);
    }
  }
}
