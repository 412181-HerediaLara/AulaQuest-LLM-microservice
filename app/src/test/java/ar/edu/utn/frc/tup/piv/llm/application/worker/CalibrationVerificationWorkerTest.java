package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationVerificationWorkerTest {
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

  @Test
  void competingWorkersUseOneClaimAndTheLoserDoesNoWork() {
    var repository = new FakeRepository();
    var deployments = new FakeDeployments();
    UUID cohort = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    var window = new CalibrationVerification(new CalibrationVerification.Identity(UUID.randomUUID(),
        cohort, activation, deployment, "2026-01"), new CalibrationVerification.RequestOrigin(
            CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.RUNNING, NOW);
    var identity = new DeploymentVerificationPort.ObservedDeployment(deployment, "fp", "provider",
        "model", "v1");
    repository.claim = Optional.of(window);
    deployments.observed = Optional.of(identity);
    deployments.baseline = Optional.of(identity);
    var fixedClock = Clock.fixed(NOW, ZoneOffset.UTC);
    var first = new CalibrationVerificationWorker(repository, deployments, fixedClock, "worker-a");
    var second = new CalibrationVerificationWorker(repository, deployments, fixedClock, "worker-b");

    assertThat(first.runOne()).isTrue();
    repository.claim = Optional.empty();
    assertThat(second.runOne()).isFalse();

    assertThat(repository.completedAt).isEqualTo(NOW);
    assertThat(repository.retryAt).isNull();
  }

  @Test
  void absentMetadataIsPersistedAsPendingAndScheduledForRetry() {
    var repository = new FakeRepository();
    var deployments = new FakeDeployments();
    UUID cohort = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    var window = new CalibrationVerification(new CalibrationVerification.Identity(UUID.randomUUID(),
        cohort, activation, UUID.randomUUID(), "2026-01"), new CalibrationVerification.RequestOrigin(
            CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.RUNNING, NOW);
    repository.claim = Optional.of(window);

    var worker = new CalibrationVerificationWorker(repository, deployments,
        Clock.fixed(NOW, ZoneOffset.UTC), "worker-a");
    worker.runOne();

    assertThat(repository.completed).isEqualTo(window.transitionTo(CalibrationVerification.Status.FAILED_OPERATIONAL));
    assertThat(repository.retryAt).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
    assertThat(repository.errorCode).isEqualTo("VERIFICATION_METADATA_UNAVAILABLE");
  }

  @Test
  void changedModelIsRecordedAsRecalibrationRequired() {
    var repository = new FakeRepository();
    var deployments = new FakeDeployments();
    UUID cohort = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    var window = new CalibrationVerification(new CalibrationVerification.Identity(UUID.randomUUID(),
        cohort, activation, deployment, "2026-01"), new CalibrationVerification.RequestOrigin(
            CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.RUNNING, NOW);
    repository.claim = Optional.of(window);
    deployments.baseline = Optional.of(new DeploymentVerificationPort.ObservedDeployment(
        deployment, "fp-v1", "provider", "model", "v1"));
    deployments.observed = Optional.of(new DeploymentVerificationPort.ObservedDeployment(
        deployment, "fp-v2", "provider", "model", "v2"));

    new CalibrationVerificationWorker(repository, deployments, Clock.fixed(NOW, ZoneOffset.UTC), "worker")
        .runOne();

    assertThat(repository.completed.state()).isEqualTo(CalibrationVerification.Status.FAILED_TOLERANCE);
  }

  @Test
  void missingFingerprintIsExplicitlyRecordedAsNotComparable() {
    var repository = new FakeRepository();
    var deployments = new FakeDeployments();
    UUID deployment = UUID.randomUUID();
    var window = new CalibrationVerification(new CalibrationVerification.Identity(UUID.randomUUID(),
        UUID.randomUUID(), UUID.randomUUID(), deployment, "fingerprint-it"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.RUNNING, NOW);
    repository.claim = Optional.of(window);
    deployments.baseline = Optional.of(new DeploymentVerificationPort.ObservedDeployment(
        deployment, "baseline", "provider", "model", "v1"));
    deployments.observed = Optional.of(new DeploymentVerificationPort.ObservedDeployment(
        deployment, null, "provider", "model", "v1"));

    new CalibrationVerificationWorker(repository, deployments, Clock.fixed(NOW, ZoneOffset.UTC), "worker")
        .runOne();

    assertThat(repository.completed.state()).isEqualTo(CalibrationVerification.Status.FAILED_OPERATIONAL);
    assertThat(repository.result.classification().safeReasonCode())
        .isEqualTo("PROVIDER_FINGERPRINT_NOT_COMPARABLE");
  }

  private static final class FakeRepository implements VerificationRepository {
    private Optional<CalibrationVerification> claim = Optional.empty();
    private CalibrationVerification completed;
    private Instant completedAt;
    private Instant retryAt;
    private String errorCode;
    private VerificationRepository.VerificationResult result;
    @Override public Optional<ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy> findPolicy(UUID cohortId) { return Optional.empty(); }
    @Override public ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy savePolicy(ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy policy) { return policy; }
    @Override public ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy savePolicy(ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy policy, UUID actorId) { return policy; }
    @Override public Optional<CalibrationVerification> findWindow(UUID activationId, String windowKey) { return Optional.empty(); }
    @Override public Optional<CalibrationVerification> findVerification(UUID verificationId) { return Optional.empty(); }
    @Override public java.util.List<CalibrationVerification> findWindows(UUID cohortId) { return java.util.List.of(); }
    @Override public CalibrationVerification saveWindow(CalibrationVerification window) { return window; }
    @Override public Optional<CalibrationVerification> claimNext(String owner, Instant now, Duration lease) { return claim; }
    @Override public int scheduleDuePolicies(Instant now) { return 0; }
    @Override public void complete(CalibrationVerification window, VerificationRepository.VerificationResult result, Instant finishedAt, Instant nextRetry, String safeErrorCode) { completed = window; this.result = result; completedAt = finishedAt; retryAt = nextRetry; errorCode = safeErrorCode; }
    @Override public void auditPolicy(VerificationRepository.PolicyAudit audit) { }
  }

  private static final class FakeDeployments implements DeploymentVerificationPort {
    private Optional<ObservedDeployment> observed = Optional.empty();
    private Optional<ObservedDeployment> baseline = Optional.empty();
    @Override public Optional<ObservedDeployment> observe(UUID deploymentId) { return observed; }
    @Override public Optional<ObservedDeployment> calibrationBaseline(UUID cohortId, UUID activationId) { return baseline; }
  }
}
