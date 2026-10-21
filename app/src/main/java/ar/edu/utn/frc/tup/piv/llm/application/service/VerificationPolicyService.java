package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Application service for durable verification schedules. */
@Service
public class VerificationPolicyService {
  /** Stable error code for a missing disable reason. */
  public static final String DISABLE_REASON_REQUIRED = "VERIFICATION_DISABLE_REASON_REQUIRED";
  /** Status the missing-policy failure has always answered. */
  private static final int LEGACY_CONFLICT = 409;
  /** Durable policy persistence port. */
  private final VerificationRepository repository;
  /** Injected time source for scheduling decisions. */
  private final Clock clock;

  /** Creates the service.
   * @param repositoryParam persistence port
   * @param clockParam injected time source */
  public VerificationPolicyService(VerificationRepository repositoryParam, Clock clockParam) {
    this.repository = repositoryParam;
    this.clock = clockParam;
  }

  /** Enables and schedules a durable policy.
   * @param courseCohortId owner cohort
   * @param actorId administrator
   * @param interval verification interval
   * @param context request trace context
   * @return saved policy */
  public VerificationPolicy enable(UUID courseCohortId, UUID actorId, Duration interval,
      RequestContext context) {
    var previous = repository.findPolicy(courseCohortId);
    var now = clock.instant();
    var next = new VerificationPolicy(courseCohortId, true, interval, now.plus(interval),
        previous.map(VerificationPolicy::lastRunAt).orElse(null));
    var saved = repository.savePolicy(next, actorId);
    repository.auditPolicy(new VerificationRepository.PolicyAudit(courseCohortId, actorId,
        new VerificationRepository.PolicyAction("POLICY_ENABLED",
            previous.map(VerificationPolicy::enabled).orElse(false), true, null),
        new VerificationRepository.AuditContext(context.requestId(), context.traceparent()), now));
    return saved;
  }

  /** Disables a policy with a mandatory reason.
   * @param courseCohortId owner cohort
   * @param actorId administrator
   * @param reason required explanation
   * @param context request trace context
   * @return saved policy */
  public VerificationPolicy disable(UUID courseCohortId, UUID actorId, String reason,
      RequestContext context) {
    if (reason == null || reason.isBlank()) {
      throw new VerificationPolicyException(courseCohortId);
    }
    var previous = repository.findPolicy(courseCohortId).orElseThrow(
        () -> policyMissing(courseCohortId));
    var now = clock.instant();
    var saved = repository.savePolicy(new VerificationPolicy(courseCohortId, false,
        previous.interval(), previous.nextDueAt(), previous.lastRunAt()), actorId);
    repository.auditPolicy(new VerificationRepository.PolicyAudit(courseCohortId, actorId,
        new VerificationRepository.PolicyAction("POLICY_DISABLED", true, false, reason.trim()),
        new VerificationRepository.AuditContext(context.requestId(), context.traceparent()), now));
    return saved;
  }

  /** Reads a configured policy and its persistence metadata.
   * @param courseCohortId policy owner
   * @return policy and response metadata
   * @throws CodedException {@code VERIFICATION_NOT_FOUND} if the policy is not configured */
  @Transactional(readOnly = true)
  public VerificationRepository.PolicyDetails getPolicy(UUID courseCohortId) {
    return repository.findPolicyDetails(courseCohortId)
        .orElseThrow(() -> CatalogCodes.calibrationConflict(
            CatalogCodes.VERIFICATION_NOT_FOUND, Map.of("courseCohortId", courseCohortId)));
  }

  /**
   * @param update policy update command
   * @return saved policy and response metadata
   */
  @Transactional
  public VerificationRepository.PolicyDetails updatePolicy(PolicyUpdate update) {
    UUID courseCohortId = update.courseCohortId();
    boolean enabled = update.enabled();
    long intervalSeconds = update.intervalSeconds();
    UUID actorId = update.actorContext().actorId();
    String reason = update.reason();
    RequestContext context = update.actorContext().requestContext();
    if (!enabled && (reason == null || reason.isBlank())) {
      throw new VerificationPolicyException(courseCohortId);
    }
    var current = repository.findPolicy(courseCohortId);
    if (enabled) {
      enable(courseCohortId, actorId, Duration.ofSeconds(intervalSeconds), context);
    } else if (current.isEmpty()) {
      enable(courseCohortId, actorId, Duration.ofSeconds(intervalSeconds), context);
      disable(courseCohortId, actorId, reason, context);
    } else {
      if (current.get().enabled()) {
        disable(courseCohortId, actorId, reason, context);
      }
      if (!current.get().interval().equals(Duration.ofSeconds(intervalSeconds))) {
        changeInterval(courseCohortId, actorId, Duration.ofSeconds(intervalSeconds));
      }
    }
    return getPolicy(courseCohortId);
  }

  /** Policy update command.
   * @param courseCohortId policy owner
   * @param enabled target state
   * @param intervalSeconds verification interval
   * @param reason disable explanation
   * @param actorContext actor and trace data */
  public record PolicyUpdate(UUID courseCohortId, boolean enabled, long intervalSeconds,
      String reason, PolicyActorContext actorContext) { }

  /**
   * @param actorId administrator
   * @param requestContext request trace context
   */
  public record PolicyActorContext(UUID actorId, RequestContext requestContext) { }

  /** Changes the interval and moves the due time from the injected clock.
   * @param courseCohortId owner cohort
   * @param actorId administrator
   * @param interval new verification interval
   * @return saved policy */
  public VerificationPolicy changeInterval(UUID courseCohortId, UUID actorId, Duration interval) {
    var previous = repository.findPolicy(courseCohortId).orElseThrow(
        () -> policyMissing(courseCohortId));
    var now = clock.instant();
    return repository.savePolicy(new VerificationPolicy(courseCohortId, previous.enabled(),
        interval, now.plus(interval), previous.lastRunAt()), actorId);
  }

  /** Domain error for a disable request without a reason. */
  public static final class VerificationPolicyException extends CodedException {
    private static final long serialVersionUID = 1L;
    /** Creates the policy exception.
     * @param courseCohortId cohort whose policy was being disabled */
    public VerificationPolicyException(UUID courseCohortId) {
      super(DISABLE_REASON_REQUIRED, CatalogCodes.calibrationConflictDetail(),
          Map.of("courseCohortId", courseCohortId));
    }
  }

  private static CodedException policyMissing(UUID courseCohortId) {
    return new CodedException(CatalogCodes.VERIFICATION_NOT_FOUND, "verification policy does not exist",
        Map.of("courseCohortId", courseCohortId)).withHttpStatus(LEGACY_CONFLICT);
  }

  /** Request tracing values forwarded to policy audit.
   * @param requestId request identifier
   * @param traceparent W3C trace context */
  public record RequestContext(String requestId, String traceparent) { }
}
