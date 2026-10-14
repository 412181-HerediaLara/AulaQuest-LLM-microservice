package ar.edu.utn.frc.tup.piv.llm.domain.requiredresource;

import java.util.UUID;

/** ID-only source event data; names deliberately do not cross this boundary.
 * @param resourceType source resource kind
 * @param resourceId source identity
 * @param courseCohortId cohort identity
 * @param sourceActive source activity flag
 * @param requiresCalibration source requirement flag
 * @param sourceVersion source version
 * @param eventId source event identity
 */
@SuppressWarnings("PMD.CommentSize")
public record RequiredResourceEventData(
    RequiredResource.ResourceType resourceType,
    UUID resourceId,
    UUID courseCohortId,
    boolean sourceActive,
    boolean requiresCalibration,
    long sourceVersion,
    UUID eventId) {
  /** Validates event identity and ordering data. */
  public RequiredResourceEventData {
    if (resourceType == null || resourceId == null || courseCohortId == null || eventId == null
        || sourceVersion < 1) {
      throw new IllegalArgumentException("Required resource event data is invalid");
    }
  }
}
