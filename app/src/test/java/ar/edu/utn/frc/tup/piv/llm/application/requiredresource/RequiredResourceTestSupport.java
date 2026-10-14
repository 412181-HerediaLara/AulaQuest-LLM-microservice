package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** In-memory test doubles for the required-resource use case tests. */
public final class RequiredResourceTestSupport {
  private RequiredResourceTestSupport() { }

  /** In-memory registry keyed by resource type/external id/cohort. */
  public static final class InMemoryRegistry implements RequiredResourceRegistryPort {
    /** Registered resources. */
    public final Map<String, RequiredResource> resources = new LinkedHashMap<>();
    /** Appended source transitions. */
    public final List<RequiredResource> activity = new ArrayList<>();
    /** Number of persisted sync batches. */
    public int syncBatches;

    @Override
    public Optional<RequiredResource> find(
        RequiredResource.ResourceType type, UUID resourceId, UUID courseCohortId) {
      return Optional.ofNullable(resources.get(key(type, resourceId, courseCohortId)));
    }

    @Override
    public List<RequiredResource> findByCourse(UUID courseCohortId) {
      return resources.values().stream()
          .filter(resource -> resource.courseCohortId().equals(courseCohortId))
          .toList();
    }

    @Override
    public RequiredResource upsert(RequiredResource resource) {
      resources.put(
          key(resource.resourceType(), resource.externalResourceId(), resource.courseCohortId()),
          resource);
      return resource;
    }

    @Override
    public void appendActivity(
        RequiredResource resource, UUID eventId, String requestId, String traceparent) {
      activity.add(resource);
    }

    @Override
    public void saveSyncBatch(UUID syncBatchId, long snapshotVersion, String requestId,
        String traceparent, int itemCount, int appliedCount, int rejectedCount) {
      syncBatches++;
    }

    private static String key(
        RequiredResource.ResourceType type, UUID resourceId, UUID courseCohortId) {
      return type.name() + "|" + resourceId + "|" + courseCohortId;
    }
  }

  /** In-memory calibration reads. */
  public static final class InMemoryCalibration implements RequiredResourceCalibrationPort {
    /** Course calibration by cohort. */
    public final Map<UUID, CalibrationStatus> byCourse = new HashMap<>();
    /** Challenge calibration by challenge|cohort. */
    public final Map<String, CalibrationStatus> byChallenge = new HashMap<>();

    @Override
    public Optional<CalibrationStatus> status(RequiredResource resource) {
      if (resource.resourceType() == RequiredResource.ResourceType.COURSE) {
        return courseStatus(resource.courseCohortId());
      }
      return challengeStatus(resource.externalResourceId(), resource.courseCohortId());
    }

    @Override
    public Optional<CalibrationStatus> courseStatus(UUID courseCohortId) {
      return Optional.ofNullable(byCourse.get(courseCohortId));
    }

    @Override
    public Optional<CalibrationStatus> challengeStatus(UUID challengeId, UUID courseCohortId) {
      return Optional.ofNullable(byChallenge.get(challengeId + "|" + courseCohortId));
    }
  }

  /** In-memory single reservation. */
  public static final class InMemoryDeduplication implements RequiredResourceDeduplicationPort {
    /** Reserved event identifiers. */
    public final Set<UUID> reserved = new HashSet<>();

    @Override
    public boolean reserve(UUID eventId, String eventType) {
      return reserved.add(eventId);
    }
  }
}
