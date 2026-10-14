package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Marks clone lineage for review and applies the review-only state machine. */
@Service
public final class CloneAuditService {
  /** Terminal review state for an accepted clone audit. */
  private static final String REVIEWED = "REVIEWED";
  /** Terminal review state for a dismissed clone audit. */
  private static final String DISMISSED = "DISMISSED";
  /** Persistence port for clone audit records. */
  private final SkillCatalogPort catalog;

  /** @param catalogParam clone audit persistence port */
  public CloneAuditService(SkillCatalogPort catalogParam) {
    this.catalog = catalogParam;
  }

  /** Marks one origin/clone pair without changing the clone version state.
   * @param command immutable lineage and request context
   */
  public void flagClonesForAudit(FlagClonesForAudit command) {
    if (command.markedByUserId() == null) {
      throw new CloneAuditReviewException("CLONE_AUDIT_MARKED_BY_REQUIRED");
    }
    if (command.originSkillVersionId().equals(command.cloneSkillVersionId())) {
      throw new CloneAuditReviewException("CLONE_AUDIT_ORIGIN_CLONE_MUST_DIFFER");
    }
    catalog.saveCloneAudit(new SkillCatalogPort.CloneAuditData(command.originSkillVersionId(),
        command.cloneSkillVersionId(), command.originIncidentId(), command.markedByUserId(),
        command.requestId(), command.traceparent()));
  }

  /** Moves REVIEW_REQUIRED to REVIEWED or DISMISSED exactly once.
   * @param command review decision and correlation context
   */
  public void reviewCloneAudit(ReviewCloneAudit command) {
    if (!REVIEWED.equals(command.status()) && !DISMISSED.equals(command.status())) {
      throw new CloneAuditReviewException("CLONE_AUDIT_INVALID_TARGET_STATUS");
    }
    if (command.reviewReasonCode() == null || command.reviewReasonCode().isBlank()) {
      throw new CloneAuditReviewException("CLONE_AUDIT_REVIEW_REASON_REQUIRED");
    }
    if (command.reviewedByUserId() == null) {
      throw new CloneAuditReviewException("CLONE_AUDIT_REVIEWED_BY_REQUIRED");
    }
    catalog.reviewCloneAudit(new SkillCatalogPort.CloneAuditReview(command.auditId(), command.status(),
        command.reviewedByUserId(), command.reviewReasonCode().trim(), command.requestId(),
        command.traceparent()));
  }

  /** @param originSkillVersionId origin version
   * @param cloneSkillVersionId clone version
   * @param originIncidentId opaque incident identifier
   * @param markedByUserId actor
   * @param requestId request correlation
   * @param traceparent W3C trace context
   */
  public record FlagClonesForAudit(UUID originSkillVersionId, UUID cloneSkillVersionId,
      UUID originIncidentId, UUID markedByUserId, String requestId, String traceparent) { }

  /** @param auditId audit row
   * @param status REVIEWED or DISMISSED
   * @param reviewedByUserId actor
   * @param reviewReasonCode required reason
   * @param requestId request correlation
   * @param traceparent W3C trace context
   */
  public record ReviewCloneAudit(UUID auditId, String status, UUID reviewedByUserId,
      String reviewReasonCode, String requestId, String traceparent) { }

  /** Clear application failure for invalid audit commands/transitions. */
  public static final class CloneAuditReviewException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** @param message stable application error code */
    public CloneAuditReviewException(String message) {
      super(message);
    }
  }
}
