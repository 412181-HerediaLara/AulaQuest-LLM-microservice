package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import java.util.List;
import java.util.UUID;

/** Persistence boundary for the versioned skills catalog. */
public interface SkillCatalogPort {
  /** @param query catalog filters
   * @return matching catalog entries */
  List<CatalogEntry> search(CatalogQuery query);
  /** @param skillVersionId version
   * @param courseId course
   * @param executionOrder order
   * @param actorId actor */
  void associate(UUID skillVersionId, UUID courseId, int executionOrder, UUID actorId);
  /** @param courseId course
   * @param skillVersionIds ordered versions
   * @param actorId actor */
  void reorder(UUID courseId, List<UUID> skillVersionIds, UUID actorId);
  /** @param tag normalized tag
   * @param actorId actor
   * @return persisted tag */
  SkillCatalogTag upsertTag(SkillCatalogTag tag, UUID actorId);
  /** @param scope visibility scope
   * @param courseId course
   * @return visible tags */
  List<SkillCatalogTag> tags(String scope, UUID courseId);
  /** @param skillVersionId version
   * @param normalizedTag tag
   * @param actorId actor */
  void attachTag(UUID skillVersionId, String normalizedTag, UUID actorId);
  /** @param audit clone lineage */
  void saveCloneAudit(CloneAuditData audit);

  /** Resolves one audit row while retaining its immutable clone lineage.
   * @param review review transition
   */
  default void reviewCloneAudit(CloneAuditReview review) {
    throw new UnsupportedOperationException("CLONE_AUDIT_REVIEW_UNSUPPORTED");
  }

  record CatalogQuery(UUID courseId, String text, String tag, String visibility, String state,
      UUID authorId, String scope) { }
  record CatalogEntry(UUID skillVersionId, UUID artifactId, String skillKey, String name,
      String description, String visibility, String state, UUID authorId, int executionOrder,
      List<String> tags, int version) { }
  record CloneAuditData(UUID originSkillVersionId, UUID cloneSkillVersionId, UUID originIncidentId,
      UUID markedByUserId, String requestId, String traceparent) { }

  record CloneAuditReview(UUID auditId, String status, UUID reviewedByUserId,
      String reviewReasonCode, String requestId, String traceparent) { }
}
