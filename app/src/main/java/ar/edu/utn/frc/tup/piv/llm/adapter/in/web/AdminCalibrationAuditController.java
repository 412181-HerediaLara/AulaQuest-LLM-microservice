package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only ADMIN calibration audit query. */
@RestController
@RequestMapping("${app.api.private-path}/admin")
public class AdminCalibrationAuditController {
  /** HTTP correlation header names. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** W3C trace correlation header name. */
  private static final String TRACEPARENT_HEADER = "traceparent";
  /** Stable invalid-request code for draft paging. */
  private static final String DRAFT_REQUEST_INVALID = "DRAFT_REQUEST_INVALID";
  /** Maximum allowable page size for admin audit queries. */
  private static final int MAX_PAGE_SIZE = 100;
  /** Default page size when omitted in query parameters. */
  private static final int DEFAULT_PAGE_SIZE = 20;
  /** Centralized ADMIN authorization policy. */
  private final CalibrationResourceAuthorization authorization;
  /** Append-only audit read port. */
  private final CalibrationAuditPort audit;
  /** Calibration drafts application service. */
  private final CalibrationDraftService drafts;
  /** Budget and institutional limits query service. */
  private final CalibrationBudgetService budget;

  /**
   * Constructs the administrator controller with required collaborators.
   *
   * @param authorizationParam centralized ADMIN decision
   * @param auditParam append-only audit query port
   * @param draftsParam draft service collaborator
   * @param budgetParam budget service collaborator
   */
  public AdminCalibrationAuditController(
      CalibrationResourceAuthorization authorizationParam,
      CalibrationAuditPort auditParam, CalibrationDraftService draftsParam,
      CalibrationBudgetService budgetParam) {
    this.authorization = authorizationParam;
    this.audit = auditParam;
    this.drafts = draftsParam;
    this.budget = budgetParam;
  }

  /**
   * Reads a safe page of calibration audit records for an authorized administrator.
   * @param reason mandatory audit purpose; criteria contains range and paging
   * @param criteria audit filters and paging
   * @param requestId request correlation; traceparent is the W3C trace context
   * @param traceparent trace context
   * @return minimized audit page
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibrations.read")
  @GetMapping("/audit-events")
  public AuditPageResponse list(
      @RequestParam String reason,
      AuditQueryParams criteria,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    if (reason == null || reason.isBlank()) {
      throw ProblemDetailsFactory.requiredField("ADMIN_REASON_REQUIRED", "reason");
    }
    int page = criteria.page();
    int size = criteria.size();
    if (requestId == null || requestId.isBlank() || page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw invalidAuditRequest(requestId, page, size);
    }
    if (criteria.from() != null && criteria.to() != null && criteria.to().isBefore(criteria.from())) {
      throw CatalogCodes.unprocessable(
          "El rango de fechas de auditoría es inválido", "to", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of());
    }
    CallerIdentity actor = resolveActor(requestId, traceparent);
    authorization.requireAdmin(actor);
    AuditQuery query = new AuditQuery(criteria.from(), criteria.to(), criteria.action(), page, size);
    AuditPage results = audit.findAll(query);
    return AuditPageResponse.from(results);
  }

  /**
   * Administrative audit filters; {@code to} is exclusive and paging is bounded.
   * @param from inclusive range start
   * @param to exclusive range end
   * @param action optional action
   * @param page page number
   * @param size page size
   */
  public record AuditQueryParams(
      Instant from,
      Instant to,
      String action,
      Integer page,
      Integer size) {
    /**
     * Compact constructor setting defaults.
     */
    public AuditQueryParams {
      if (page == null) {
        page = 0;
      }
      if (size == null) {
        size = DEFAULT_PAGE_SIZE;
      }
    }
  }

  /**
   * @param reason mandatory purpose
   * @param page page number
   * @param size page size
   * @param requestId request correlation
   * @param traceparent trace context
   * @return minimized draft page */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibrations.read")
  @GetMapping("/calibration-drafts")
  public AdminDraftPageResponse listDrafts(
      @RequestParam String reason,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    if (requestId == null || requestId.isBlank()) {
      throw ProblemDetailsFactory.requiredField(DRAFT_REQUEST_INVALID, REQUEST_ID_HEADER);
    }
    return AdminDraftPageResponse.from(drafts.listAdmin(page, size, reason, resolveActor(requestId, traceparent)));
  }

  /**
   * Reads one minimized administrative draft projection for the supplied purpose.
   * @param draftId draft identifier
   * @param reason mandatory access purpose
   * @param requestId request correlation
   * @param traceparent trace context
   * @return minimized draft metadata
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibrations.read")
  @GetMapping("/calibration-drafts/{draftId}")
  public AdminDraftResponse getDraft(
      @PathVariable UUID draftId, @RequestParam String reason,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    return AdminDraftResponse.from(drafts.getAdmin(draftId, reason, resolveActor(requestId, traceparent)));
  }

  /**
   * Creates an immutable global policy version after administrator authorization.
   * @param reason mandatory audit purpose
   * @param request proposed limits
   * @param requestId request correlation
   * @param traceparent trace context
   * @return saved policy version
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibration.write")
  @PutMapping("/calibration-limits")
  public CalibrationLimitsResponse updateLimits(
      @RequestParam String reason, @RequestBody LimitUpdateRequest request,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    CallerIdentity actor = resolveActor(requestId, traceparent);
    authorization.requireAdmin(actor);
    var policy = new CalibrationLimitPolicyPort.LimitPolicy(UUID.randomUUID(), null,
        request.limits().toPort(), request.effectiveFrom(), null);
    return CalibrationLimitsResponse.from(budget.savePolicy(null, policy, reason, actor));
  }

  /**
   * Limit policy body with its effective timestamp.
   * @param limits proposed threshold values
   * @param effectiveFrom effective timestamp
   */
  public record LimitUpdateRequest(
      @JsonProperty("limits") LimitsRequest limits,
      @JsonProperty("effective_from") Instant effectiveFrom) {
  }

  /**
   * Wire-safe skill and request thresholds.
   * @param maxSkillCount maximum skills
   * @param maxSkillBytes aggregate skill bytes
   * @param maxContextTokens context tokens
   * @param maxRequestsPerWindow requests per window
   * @param windowSeconds rate limit duration
   */
  public record LimitsRequest(
      @JsonProperty("max_skill_count") Integer maxSkillCount,
      @JsonProperty("max_skill_bytes") Long maxSkillBytes,
      @JsonProperty("max_context_tokens") Long maxContextTokens,
      @JsonProperty("max_requests_per_window") Integer maxRequestsPerWindow,
      @JsonProperty("window_seconds") Integer windowSeconds) {
    CalibrationLimitPolicyPort.Limits toPort() {
      return new CalibrationLimitPolicyPort.Limits(maxSkillCount, maxSkillBytes,
          maxContextTokens, maxRequestsPerWindow, windowSeconds);
    }
  }

  /**
   * Wire-safe policy version and its effective interval and thresholds.
   * @param policyId policy identifier
   * @param courseId course scope; null is global
   * @param effectiveFrom interval start
   * @param effectiveTo optional interval end
   * @param limits configured thresholds
   */
  public record CalibrationLimitsResponse(
      @JsonProperty("policy_id") UUID policyId,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty("effective_from") Instant effectiveFrom,
      @JsonProperty("effective_to") Instant effectiveTo,
      @JsonProperty("limits") LimitsRequest limits) {
    static CalibrationLimitsResponse from(CalibrationLimitPolicyPort.LimitPolicy policy) {
      var limits = policy.limits();
      return new CalibrationLimitsResponse(policy.policyId(), policy.courseId(), policy.effectiveFrom(),
          policy.effectiveTo(), new LimitsRequest(limits.maxSkillCount(), limits.maxSkillBytes(),
              limits.maxContextTokens(), limits.maxRequestsPerWindow(), limits.windowSeconds()));
    }
  }

  /* Wire-safe minimized metadata for one administrative draft. */
  public record AdminDraftResponse(
      @JsonProperty("draft_id") UUID draftId, @JsonProperty("course_id") UUID courseId,
      @JsonProperty("challenge_id") UUID challengeId, @JsonProperty("target_type") String targetType,
      @JsonProperty("revision") long revision, @JsonProperty("state") String state,
      @JsonProperty("created_at") Instant createdAt, @JsonProperty("updated_at") Instant updatedAt) {
    private static AdminDraftResponse from(CalibrationDraftService.AdminDraft draft) {
      return new AdminDraftResponse(draft.draftId(), draft.courseId(), draft.challengeId(), draft.targetType(),
          draft.revision(), draft.state(), draft.createdAt(), draft.updatedAt());
    }
  }

  /**
   * Wire-safe page of minimized administrative drafts.
   *
   * @param items minimized draft items
   * @param page page number
   * @param size page size
   * @param totalElements matching count
   */
  public record AdminDraftPageResponse(List<AdminDraftResponse> items,
      @JsonProperty("page") int page, @JsonProperty("size") int size,
      @JsonProperty("total_elements") long totalElements) {
    /**
     * Defensive copy constructor.
     */
    public AdminDraftPageResponse {
      items = List.copyOf(items);
    }

    private static AdminDraftPageResponse from(CalibrationDraftService.AdminDraftPage page) {
      return new AdminDraftPageResponse(page.items().stream().map(AdminDraftResponse::from).toList(),
          page.page(), page.size(), page.totalElements());
    }
  }

  private static CodedException invalidAuditRequest(String requestId, int page, int size) {
    List<Map<String, Object>> errors = new ArrayList<>();
    if (requestId == null || requestId.isBlank()) {
      errors.add(
          ProblemDetailsFactory.validationError(REQUEST_ID_HEADER, LlmErrorCode.VALIDATION_REQUIRED));
    }
    errors.addAll(ProblemDetailsFactory.pagingErrors(page, size, MAX_PAGE_SIZE));
    return ProblemDetailsFactory.invalidFields(DRAFT_REQUEST_INVALID, errors);
  }

  private CallerIdentity resolveActor(String requestId, String traceparent) {
    org.springframework.security.core.Authentication authentication =
        org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    HumanPrincipalSupport.requireUserWithRole("ADMIN");
    var details = GatewayIdentitySupport.detailsOf(authentication);
    String authenticatedUser = details.authenticatedUser();
    UUID userId;
    try {
      userId = UUID.fromString(authenticatedUser);
    } catch (RuntimeException exception) {
      throw LlmErrorCode.FORBIDDEN.exception("ADMIN_FORBIDDEN", exception);
    }
    return new CallerIdentity(authentication == null ? null : authentication.getName(),
        userId, requestId, traceparent);
  }

  /**
   * Safe API projection retains identifiers and correlation without internal blobs.
   * @param items minimized audit records; page and size select the requested page
   * @param page zero-based page number
   * @param size page size
   * @param totalElements total matching event count
   */
  public record AuditPageResponse(
      List<AuditItem> items,
      @JsonProperty("page") int page,
      @JsonProperty("size") int size,
      @JsonProperty("total_elements") long totalElements) {
    /**
     * Defensive copy constructor.
     */
    public AuditPageResponse {
      items = List.copyOf(items);
    }

    static AuditPageResponse from(AuditPage page) {
      return new AuditPageResponse(page.events().stream().map(AuditItem::from).toList(),
          page.page(), page.size(), page.totalElements());
    }
  }

  /* Safe audit projection: identifiers, action, correlation, and timestamp. */
  public record AuditItem(
      @JsonProperty("event_id") UUID eventId,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty("challenge_id") UUID challengeId,
      @JsonProperty("calibration_run_id") UUID calibrationRunId,
      @JsonProperty("actor_id") UUID actorId,
      @JsonProperty("actor_role") String actorRole,
      @JsonProperty("action") String action,
      @JsonProperty("reason_code") String reasonCode,
      @JsonProperty("request_id") String requestId,
      @JsonProperty("traceparent") String traceparent,
      @JsonProperty("details") Map<String, String> details,
      @JsonProperty("occurred_at") Instant occurredAt) {
    private static AuditItem from(AuditEvent event) {
      var metadata = event.metadata();
      return new AuditItem(event.eventId(), metadata.scope().courseId(), metadata.scope().challengeId(),
          metadata.scope().calibrationRunId(), metadata.actor().actorId(), metadata.actor().actorRole(),
          metadata.action().action(), metadata.action().reasonCode(), metadata.correlation().requestId(),
          metadata.correlation().traceparent(), metadata.evidence().safeDetails(),
          metadata.evidence().occurredAt());
    }
  }
}
