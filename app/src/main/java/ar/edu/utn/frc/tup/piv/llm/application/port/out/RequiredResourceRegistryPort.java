package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for the ID-only required-resource registry. */
@SuppressWarnings("PMD.CommentSize")
public interface RequiredResourceRegistryPort {
  /** Finds a source projection.
   * @param type resource kind
   * @param resourceId source id
   * @param courseCohortId cohort id
   * @return matching resource, when registered
   */
  Optional<RequiredResource> find(RequiredResource.ResourceType type, UUID resourceId,
      UUID courseCohortId);

  /** @param courseCohortId cohort id
   * @return resources in the cohort
   */
  List<RequiredResource> findByCourse(UUID courseCohortId);

  /** @param resource source projection
   * @return persisted projection
   */
  RequiredResource upsert(RequiredResource resource);

  /** Records an idempotent source transition.
   * @param resource source projection
   * @param eventId source event
   * @param requestId request id
   * @param traceparent trace context
   */
  void appendActivity(RequiredResource resource, UUID eventId, String requestId,
      String traceparent);

  /** Persists complete-sync audit data.
   * @param syncBatchId batch id
   * @param snapshotVersion source snapshot version
   * @param requestId request id
   * @param traceparent trace context
   * @param itemCount item count
   * @param appliedCount applied count
   * @param rejectedCount rejected count
   */
  void saveSyncBatch(UUID syncBatchId, long snapshotVersion, String requestId, String traceparent,
      int itemCount, int appliedCount, int rejectedCount);
}
