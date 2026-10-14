package ar.edu.utn.frc.tup.piv.llm.domain.requiredresource;

import java.util.UUID;

// ID-only source event data; names do not cross this boundary.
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
