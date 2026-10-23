package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Claims verification windows with leases and records explicit pending outcomes. */
@Component
public final class CalibrationVerificationWorker {
  /** Lease duration prevents concurrent work and permits recovery after process loss. */
  private static final Duration LEASE = Duration.ofMinutes(2);
  /** Retry interval used when no durable policy exists yet. */
  private static final Duration DEFAULT_RETRY = Duration.ofMinutes(5);
  /** Stable classification for unavailable verification metadata. */
  private static final String METADATA_UNAVAILABLE = "VERIFICATION_METADATA_UNAVAILABLE";
  /** Durable verification persistence port. */
  private final VerificationRepository repository;
  /** Deployment metadata adapter. */
  private final DeploymentVerificationPort deployments;
  /** Injected time source. */
  private final Clock clock;
  /** Unique lease owner for this worker instance. */
  private final String owner;

  /** Creates a worker with a unique lease identity.
   * @param repositoryParam verification persistence port
   * @param deploymentsParam deployment observation port
   * @param clockParam injected time source */
  @Autowired
  public CalibrationVerificationWorker(VerificationRepository repositoryParam,
      DeploymentVerificationPort deploymentsParam, Clock clockParam) {
    this(repositoryParam, deploymentsParam, clockParam, UUID.randomUUID().toString());
  }

  CalibrationVerificationWorker(VerificationRepository repositoryParam,
      DeploymentVerificationPort deploymentsParam, Clock clockParam, String ownerParam) {
    this.repository = repositoryParam;
    this.deployments = deploymentsParam;
    this.clock = clockParam;
    this.owner = ownerParam;
  }

  /** Claims one queued or due retry window. */
  @Scheduled(
      initialDelayString = "${llm.calibrations.verification-initial-delay-ms:0}",
      fixedDelayString = "${llm.calibrations.verification-poll-ms:5000}")
  public void poll() {
    repository.scheduleDuePolicies(clock.instant());
    runOne();
  }

  /** Claims and processes at most one due window.
   * Concurrent workers skip locked rows.
   * @return {@code true} when one window was claimed */
  public boolean runOne() {
    var now = clock.instant();
    var window = repository.claimNext(owner, now, LEASE);
    if (window.isEmpty()) {
      return false;
    }
    process(window.get(), now);
    return true;
  }

  private void process(CalibrationVerification window, java.time.Instant now) {
    var observed = deployments.observe(window.deploymentId());
    var baseline = deployments.calibrationBaseline(window.courseCohortId(), window.activationId());
    var state = resultState(baseline, observed);
    var complete = window.transitionTo(state);
    var validity = validityFor(state);
    var metadata = observed.orElse(null);
    var snapshot = metadata == null ? null : new VerificationRepository.DeploymentSnapshot(
        metadata.providerFingerprint(), metadata.provider(), metadata.model(), metadata.modelVersion());
    var classification = new VerificationRepository.ResultClassification(state.name(), validity,
        metadata == null ? "UNAVAILABLE" : "AVAILABLE", reasonFor(state, observed, baseline));
    var attempt = new VerificationRepository.VerificationResult(null, snapshot, classification, now);
    var policyInterval = repository.findPolicy(window.courseCohortId())
        .map(policy -> policy.interval()).orElse(DEFAULT_RETRY);
    var retryAt = state == CalibrationVerification.Status.FAILED_OPERATIONAL
        ? now.plus(policyInterval) : null;
    var errorCode = state == CalibrationVerification.Status.FAILED_OPERATIONAL
        ? METADATA_UNAVAILABLE : null;
    repository.complete(complete, attempt, now, retryAt, errorCode);
  }

  private static CalibrationVerification.Status resultState(
      java.util.Optional<DeploymentVerificationPort.ObservedDeployment> baseline,
      java.util.Optional<DeploymentVerificationPort.ObservedDeployment> observed) {
    if (observed.isEmpty() || baseline.isEmpty()) {
      return CalibrationVerification.Status.FAILED_OPERATIONAL;
    }
    if (baseline.get().providerFingerprint() == null
        || observed.get().providerFingerprint() == null) {
      return CalibrationVerification.Status.FAILED_OPERATIONAL;
    }
    return sameIdentity(baseline.get(), observed.get())
        ? CalibrationVerification.Status.PASSED : CalibrationVerification.Status.FAILED_TOLERANCE;
  }

  private static String validityFor(CalibrationVerification.Status state) {
    return switch (state) {
      case PASSED -> "VALID";
      case FAILED_TOLERANCE -> "RECALIBRATION_REQUIRED";
      case FAILED_OPERATIONAL -> "VERIFICATION_PENDING";
      case QUEUED, RUNNING, CANCELLED -> throw new IllegalStateException("invalid result state");
    };
  }

  private static String reasonFor(CalibrationVerification.Status state,
      java.util.Optional<DeploymentVerificationPort.ObservedDeployment> observed,
      java.util.Optional<DeploymentVerificationPort.ObservedDeployment> baseline) {
    if (observed.isEmpty()) {
      return "DEPLOYMENT_METADATA_UNAVAILABLE";
    }
    if (baseline.isEmpty()) {
      return "ACTIVE_CALIBRATION_UNAVAILABLE";
    }
    if (state == CalibrationVerification.Status.FAILED_TOLERANCE) {
      return "DEPLOYMENT_IDENTITY_CHANGED";
    }
    if (state == CalibrationVerification.Status.FAILED_OPERATIONAL
        && observed.isPresent() && baseline.isPresent()
        && (observed.get().providerFingerprint() == null
            || baseline.get().providerFingerprint() == null)) {
      return "PROVIDER_FINGERPRINT_NOT_COMPARABLE";
    }
    return null;
  }

  private static boolean sameIdentity(DeploymentVerificationPort.ObservedDeployment baseline,
      DeploymentVerificationPort.ObservedDeployment observed) {
    return java.util.Objects.equals(baseline.provider(), observed.provider())
        && java.util.Objects.equals(baseline.model(), observed.model())
        && java.util.Objects.equals(baseline.modelVersion(), observed.modelVersion())
        && java.util.Objects.equals(baseline.providerFingerprint(), observed.providerFingerprint());
  }
}
