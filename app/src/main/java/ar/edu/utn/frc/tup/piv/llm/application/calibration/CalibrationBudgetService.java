package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Calculates safe estimates and reserves Gateway quota for calibration runs. */
@Service
public class CalibrationBudgetService {
  /** Minimum reservation lease accepted by the service. */
  private static final long MIN_RESERVATION_LEASE_SECONDS = 1;
  /** Error code for unavailable deployment limits. */
  private static final String PROVIDER_LIMITS_UNAVAILABLE = "PROVIDER_LIMITS_UNAVAILABLE";
  /** Draft selection lookup used to resolve calibration resources. */
  private final CalibrationDraftPort drafts;
  /** Institutional policy source for calibration budgets. */
  private final CalibrationLimitPolicyPort limits;
  /** Certified deployment capability lookup from the Gateway. */
  private final ProviderCapabilityPort capabilities;
  /** Gateway quota reservation boundary. */
  private final GatewayBudgetPort gatewayBudget;
  /** Optional append-only audit boundary. */
  private final CalibrationAuditPort audit;
  /** Time source for policy and reservation checks. */
  private final Clock clock;
  /** Skill content lookup used to enforce aggregate upload limits. */
  private final SkillManagementUseCase skills;

  /** @param draftsParam drafts
   * @param limitsParam policies
   * @param capabilitiesParam metadata
   * @param gatewayBudgetParam quota
   * @param auditParam audit
   * @param skillsParam skills */
  @Autowired
  public CalibrationBudgetService(
      CalibrationDraftPort draftsParam,
      CalibrationLimitPolicyPort limitsParam,
      ProviderCapabilityPort capabilitiesParam,
      GatewayBudgetPort gatewayBudgetParam,
      CalibrationAuditPort auditParam,
      SkillManagementUseCase skillsParam) {
    this(draftsParam, limitsParam, capabilitiesParam, gatewayBudgetParam,
        new OptionalCollaborators(auditParam, skillsParam), Clock.systemUTC());
  }

  /** @param draftsParam drafts
   * @param limitsParam policies
   * @param capabilitiesParam metadata
   * @param gatewayBudgetParam quota
   * @param clockParam clock */
  public CalibrationBudgetService(
      CalibrationDraftPort draftsParam,
      CalibrationLimitPolicyPort limitsParam,
      ProviderCapabilityPort capabilitiesParam,
      GatewayBudgetPort gatewayBudgetParam,
      Clock clockParam) {
    this(draftsParam, limitsParam, capabilitiesParam, gatewayBudgetParam,
        new OptionalCollaborators(null, null), clockParam);
  }

  /** @param draftsParam drafts
   * @param limitsParam policies
   * @param capabilitiesParam metadata
   * @param gatewayBudgetParam quota
   * @param optionalCollaborators optional ports
   * @param clockParam clock */
  private CalibrationBudgetService(
      CalibrationDraftPort draftsParam,
      CalibrationLimitPolicyPort limitsParam,
      ProviderCapabilityPort capabilitiesParam,
      GatewayBudgetPort gatewayBudgetParam,
      OptionalCollaborators optionalCollaborators,
      Clock clockParam) {
    this.drafts = draftsParam;
    this.limits = limitsParam;
    this.capabilities = capabilitiesParam;
    this.gatewayBudget = gatewayBudgetParam;
    this.audit = optionalCollaborators.audit();
    this.clock = clockParam;
    this.skills = optionalCollaborators.skills();
  }

  /** Creates a new temporal policy version after trusted ADMIN authorization.
   * @param courseId optional policy course scope; null means global
   * @param policy limits and effective start
   * @param reason administrative reason
   * @param actor trusted caller identity already authorized as ADMIN
   * @return persisted policy version
   */
  @Transactional
  public CalibrationLimitPolicyPort.LimitPolicy savePolicy(
      UUID courseId, CalibrationLimitPolicyPort.LimitPolicy policy, String reason, CallerIdentity actor) {
    if (reason == null || reason.isBlank()) {
      throw CatalogCodes.unprocessable(
          "Calibration policy write request is invalid",
          "reason", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (actor == null || actor.delegatedUserId() == null
        || policy == null || !java.util.Objects.equals(courseId, policy.courseId())) {
      throw new IllegalArgumentException("Calibration policy write request is invalid");
    }
    CalibrationLimitPolicyPort.LimitPolicy saved = limits.saveVersion(policy, actor.delegatedUserId(), reason);
    if (audit == null) {
      throw new IllegalStateException("Calibration policy audit is unavailable");
    }
    audit.append(new CalibrationAuditPort.AuditEvent(UUID.randomUUID(),
          new CalibrationAuditPort.AuditMetadata(
              new CalibrationAuditPort.AuditScope(courseId, null, null),
              new CalibrationAuditPort.AuditActor(actor.delegatedUserId(), "ADMIN"),
              new CalibrationAuditPort.AuditAction("LIMIT_POLICY_VERSION_CREATED", reason),
              new CalibrationAuditPort.AuditCorrelation(actor.requestId(), actor.traceparent()),
              new CalibrationAuditPort.AuditEvidence(
                  new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
                  Map.of("policyId", saved.policyId().toString()), Instant.now(clock)))));
    return saved;
  }

  /** Returns the current policy, if configured.
   * @param courseId course scope
   * @return effective policy
   */
  public java.util.Optional<CalibrationLimitPolicyPort.LimitPolicy> findEffectivePolicy(UUID courseId) {
    return limits.findEffective(courseId, Instant.now(clock));
  }

  /** Computes the smaller provider and institutional context cap.
   * @param draftId draft identifier
   * @param deploymentId chosen Gateway deployment
   * @return token cap
   */
  public long effectiveContextLimit(UUID draftId, UUID deploymentId) {
    CalibrationDraft draft = requireDraft(draftId);
    ProviderCapabilityPort.CapabilitySnapshot provider = capabilities.findByDeployment(deploymentId)
        .orElseThrow(CalibrationBudgetService::providerLimitsUnavailable);
    long providerLimit = provider.contextWindowTokens();
    long institutionalLimit = limits.findEffective(draft.courseId(), Instant.now(clock))
        .map(CalibrationLimitPolicyPort.LimitPolicy::maxContextTokens)
        .filter(value -> value != null && value > 0)
        .map(Long::longValue)
        .orElse(providerLimit);
    return Math.min(providerLimit, institutionalLimit);
  }

  /** Requires certified current deployment metadata before admitting a draft run.
   * @param draftId private draft identifier
   * @param deploymentId server selected deployment
   */
  public void requireProviderCapabilities(UUID draftId, UUID deploymentId) {
    effectiveContextLimit(draftId, deploymentId);
  }

  /** Validates uploaded skills against configured count and byte policy.
   * @param courseId course scope
   * @param markdown uploaded Markdown
   * @param selectedSkillVersionIds currently selected immutable skill versions
   */
  public void validateSkillUpload(UUID courseId, String markdown, List<UUID> selectedSkillVersionIds) {
    if (markdown == null || markdown.isBlank()) {
      throw new SkillManagementService.SkillRequestInvalidException("El contenido de skill es obligatorio");
    }
    CalibrationLimitPolicyPort.LimitPolicy policy = limits.findEffective(courseId, Instant.now(clock))
        .orElse(null);
    if (policy == null) {
      return;
    }
    Integer maxCount = policy.maxSkillCount();
    if (maxCount != null && selectedSkillVersionIds.size() >= maxCount) {
      throw new CodedException(
          CatalogCodes.CALIBRATION_BUDGET_EXCEEDED,
          "Calibration skill count limit exceeded",
          Map.of("limit", maxCount));
    }
    Long maxBytes = policy.maxSkillBytes();
    long bytes = markdown.getBytes(StandardCharsets.UTF_8).length;
    if (maxBytes != null) {
      if (skills == null) {
        throw new IllegalStateException("Skill content policy lookup is unavailable");
      }
      for (UUID skillVersionId : selectedSkillVersionIds) {
        SkillManagementUseCase.Result selected = skills.content(skillVersionId);
        bytes += selected.contentMarkdown().getBytes(StandardCharsets.UTF_8).length;
      }
    }
    if (maxBytes != null && bytes > maxBytes) {
      throw new CodedException(
          CatalogCodes.CALIBRATION_BUDGET_EXCEEDED,
          "Calibration skill size limit exceeded",
          Map.of("limitBytes", maxBytes));
    }
  }

  /** Validates a tokenized draft profile against context limits.
   * Uses the certified tokenizer identified by Gateway metadata.
   * @param draftId draft identifier
   * @param deploymentId chosen Gateway deployment
   * @param estimatedTokens aggregate profile token estimate
   * @return immutable estimate
   */
  public ContextEstimate estimate(UUID draftId, UUID deploymentId, long estimatedTokens) {
    if (estimatedTokens < 0) {
      throw new IllegalArgumentException("Estimated tokens must be non-negative");
    }
    long limit = effectiveContextLimit(draftId, deploymentId);
    if (estimatedTokens > limit) {
      throw new CodedException(
          CatalogCodes.CALIBRATION_BUDGET_EXCEEDED,
          "Calibration context budget exceeded",
          Map.of("limitTokens", limit));
    }
    return new ContextEstimate(estimatedTokens, limit);
  }

  /** Reserves quota for the draft's run through the Gateway budget ledger.
   * @param command immutable reservation inputs
   * @return persisted Gateway hold
   */
  public final BudgetReservation reserve(ReservationCommand command) {
    UUID draftId = command.draftId();
    UUID runId = command.runId();
    UUID deploymentId = command.deploymentId();
    int calls = command.calls();
    long tokens = command.tokens();
    double costUsd = command.costUsd();
    Instant leaseUntil = command.leaseUntil();
    CallerIdentity actor = command.actor();
    CalibrationDraft draft = requireDraft(draftId);
    ResourceSelection selection = drafts.findResourceSelection(draftId)
        .orElseThrow(CalibrationResourceAuthorization::notFound);
    if (selection.challengeId() != null && !selection.challengeId().equals(draft.challengeId())) {
      throw CalibrationResourceAuthorization.notFound();
    }
    ContextEstimate estimate = estimate(draftId, deploymentId, tokens);
    if (calls < 1 || costUsd < 0 || leaseUntil == null || actor == null
        || actor.delegatedUserId() == null || runId == null) {
      throw new IllegalArgumentException("Calibration reservation profile is invalid");
    }
    if (leaseUntil.isBefore(Instant.now(clock).plus(Duration.ofSeconds(MIN_RESERVATION_LEASE_SECONDS)))) {
      throw new IllegalArgumentException("Calibration reservation lease is invalid");
    }
    return gatewayBudget.reserve(new GatewayBudgetPort.ReservationRequest(
        ModelFunction.EVALUATOR, actor.delegatedUserId(), runId, draft.courseId(), calls,
        estimate.estimatedTokens(), costUsd, leaseUntil, actor.requestId(), actor.traceparent()));
  }

  private CalibrationDraft requireDraft(UUID draftId) {
    return drafts.findById(draftId).orElseThrow(CalibrationResourceAuthorization::notFound);
  }

  private static CodedException providerLimitsUnavailable() {
    return new CodedException(
        CatalogCodes.CALIBRATION_DEPENDENCY_FAILURE,
        PROVIDER_LIMITS_UNAVAILABLE,
        Map.of("dependency", "gateway"));
  }

  /** Optional audit and skill collaborators.
   * @param audit append-only audit boundary
   * @param skills skill content lookup
   */
  private record OptionalCollaborators(CalibrationAuditPort audit, SkillManagementUseCase skills) { }

  public record ReservationCommand(UUID draftId, UUID runId, UUID deploymentId, int calls,
      long tokens, double costUsd, Instant leaseUntil, CallerIdentity actor) { }

  /** Immutable estimate and effective context cap.
   * @param estimatedTokens deterministic estimated token count
   * @param effectiveLimit minimum certified and institutional context cap
   */
  public record ContextEstimate(long estimatedTokens, long effectiveLimit) { }
}
