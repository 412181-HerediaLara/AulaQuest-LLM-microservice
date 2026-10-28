package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consulta ADMIN de borradores de calibración minimizados.
 */
@RestController
@RequestMapping("${app.api.private-path}/admin")
public class AdminCalibrationDraftController {
  /**
   * HTTP correlation header names.
   */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /**
   * W3C trace correlation header name.
   */
  private static final String TRACEPARENT_HEADER = "traceparent";
  /**
   * Stable invalid-request code for draft paging.
   */
  private static final String DRAFT_REQUEST_INVALID = "DRAFT_REQUEST_INVALID";
  /**
   * Calibration drafts application service.
   */
  private final CalibrationDraftService drafts;

  /**
   * Constructs the administrator controller with its draft service.
   *
   * @param draftsParam draft service collaborator
   */
  public AdminCalibrationDraftController(CalibrationDraftService draftsParam) {
    this.drafts = draftsParam;
  }

  /**
   * @param reason mandatory purpose
   * @param page page number
   * @param size page size
   * @param requestId request correlation
   * @param traceparent trace context
   * @return minimized draft page */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibration-admin.read", legacyRoles = {ADMIN_ROLE})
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
    return AdminDraftPageResponse.from(
        drafts.listAdmin(page, size, reason, resolveActor(requestId, traceparent)));
  }

  /**
   * Reads one minimized administrative draft projection for the supplied.
   * @param draftId draft identifier
   * @param reason mandatory access purpose
   * @param requestId request correlation
   * @param traceparent trace context
   * @return minimized draft metadata
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibration-admin.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping("/calibration-drafts/{draftId}")
  public AdminDraftResponse getDraft(
      @PathVariable UUID draftId, @RequestParam String reason,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    if (requestId == null || requestId.isBlank()) {
      throw ProblemDetailsFactory.requiredField(DRAFT_REQUEST_INVALID, REQUEST_ID_HEADER);
    }
    return AdminDraftResponse.from(
        drafts.getAdmin(draftId, reason, resolveActor(requestId, traceparent)));
  }

  /* Wire-safe minimized metadata for one administrative draft. */
  public record AdminDraftResponse(
      @JsonProperty("draft_id") UUID draftId, @JsonProperty("course_id") UUID courseId,
      @JsonProperty("challenge_id") UUID challengeId, @JsonProperty("target_type") String targetType,
      @JsonProperty("revision") long revision, @JsonProperty("state") String state,
      @JsonProperty("created_at") Instant createdAt, @JsonProperty("updated_at") Instant updatedAt) {
    private static AdminDraftResponse from(CalibrationDraftService.AdminDraft draft) {
      return new AdminDraftResponse(draft.draftId(), draft.courseId(), draft.challengeId(),
          draft.targetType(), draft.revision(), draft.state(), draft.createdAt(), draft.updatedAt());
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
      return new AdminDraftPageResponse(
          page.items().stream().map(AdminDraftResponse::from).toList(),
          page.page(), page.size(), page.totalElements());
    }
  }

  private CallerIdentity resolveActor(String requestId, String traceparent) {
    org.springframework.security.core.Authentication authentication =
        org.springframework.security.core.context.SecurityContextHolder.getContext()
            .getAuthentication();
    HumanPrincipalSupport.requireUser();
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
}
