package ar.edu.utn.frc.tup.piv.llm.domain.requiredresource;

import java.time.Instant;
import java.util.UUID;

/** A course or challenge explicitly registered by the Courses service.
 * @param resourceId local identity
 * @param resourceType source resource kind
 * @param externalResourceId source identity
 * @param courseCohortId cohort identity
 * @param sourceActive source activity flag
 * @param requiresCalibration source requirement flag
 * @param sourceVersion source version
 * @param lastSourceEventId last source event
 * @param registeredAt registration time
 * @param updatedAt last update time
 * @param deactivatedAt deactivation time
 * @param reactivatedAt reactivation time
 */
@SuppressWarnings("PMD.CommentSize")
public record RequiredResource(
    UUID resourceId,
    ResourceType resourceType,
    UUID externalResourceId,
    UUID courseCohortId,
    boolean sourceActive,
    boolean requiresCalibration,
    long sourceVersion,
    UUID lastSourceEventId,
    Instant registeredAt,
    Instant updatedAt,
    Instant deactivatedAt,
    Instant reactivatedAt) {
  /** Validates the registry invariants. */
  public RequiredResource {
    if (resourceType == null || externalResourceId == null || courseCohortId == null) {
      throw new IllegalArgumentException("Required resource identity is required");
    }
    if (sourceVersion < minimumVersion()) {
      throw new IllegalArgumentException("Source version must be positive");
    }
    if (resourceType == ResourceType.CHALLENGE && externalResourceId.equals(courseCohortId)) {
      throw new IllegalArgumentException("A challenge cannot have the course cohort id");
    }
  }

  /** @return a source event transition that deactivates the resource */
  public RequiredResource deactivate(Instant changedAt, UUID eventId, long version) {
    return transition(false, changedAt, eventId, version, deactivatedAt == null ? changedAt
        : deactivatedAt, reactivatedAt);
  }

  /** @return a source event transition that reactivates the resource */
  public RequiredResource reactivate(Instant changedAt, UUID eventId, long version) {
    return transition(true, changedAt, eventId, version, deactivatedAt, changedAt);
  }

  private RequiredResource transition(boolean active, Instant changedAt, UUID eventId,
      long version, Instant deactivated, Instant reactivated) {
    if (changedAt == null || eventId == null || version < sourceVersion) {
      throw new IllegalArgumentException("A valid ordered source transition is required");
    }
    return new RequiredResource(resourceId, resourceType, externalResourceId, courseCohortId,
        active, requiresCalibration, version, eventId, registeredAt, changedAt, deactivated,
        reactivated);
  }

  private static long minimumVersion() {
    return 1L;
  }

  /** Resource kind owned by the Courses service. */
  public enum ResourceType { COURSE, CHALLENGE }
}
