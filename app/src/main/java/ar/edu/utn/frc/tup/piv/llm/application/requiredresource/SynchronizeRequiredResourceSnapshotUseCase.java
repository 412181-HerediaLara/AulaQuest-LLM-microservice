package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort.SyncBatch;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies an idempotent Courses snapshot; absent rows remain unchanged. */
@Service
public class SynchronizeRequiredResourceSnapshotUseCase {
  /** Registry that owns the ID-only projection. */
  private final RequiredResourceRegistryPort registry;

  /** @param registryParam resource persistence */
  public SynchronizeRequiredResourceSnapshotUseCase(RequiredResourceRegistryPort registryParam) {
    this.registry = registryParam;
  }

  /** Applies one upsert-only snapshot without deactivating absent rows.
   * @param command complete snapshot
   * @return applied item count */
  @Transactional
  public int execute(SyncCommand command) {
    validate(command);
    int applied = 0;
    for (SyncItem item : command.items()) {
      applied += applyItem(item) ? 1 : 0;
    }
    registry.saveSyncBatch(new SyncBatch(command.syncBatchId(), command.snapshotVersion(),
        command.requestId(), command.traceparent(), command.items().size(), applied, 0));
    return applied;
  }

  private boolean applyItem(SyncItem item) {
    validateItem(item);
    var current = registry.find(item.resourceType(), item.resourceId(), item.courseCohortId());
    if (current.isPresent()) {
      var existing = current.get();
      if (item.sourceVersion() < existing.sourceVersion()) {
        return false;
      }
      if (item.sourceVersion() == existing.sourceVersion()) {
        boolean samePayload = existing.sourceActive() == item.sourceActive()
            && existing.requiresCalibration() == item.requiresCalibration();
        if (!samePayload) {
          throw new VersionConflictException("REQUIRED_RESOURCE_VERSION_CONFLICT");
        }
        return false;
      }
    }
    var now = Instant.now();
    var previous = current.orElse(null);
    registry.upsert(new RequiredResource(
        previous == null ? null : previous.resourceId(), item.resourceType(), item.resourceId(),
        item.courseCohortId(), item.sourceActive(), item.requiresCalibration(), item.sourceVersion(),
        null, previous == null ? now : previous.registeredAt(), now,
        item.sourceActive() ? null : now, item.sourceActive() ? now : null));
    return true;
  }

  private static void validate(SyncCommand command) {
    if (command == null || command.syncBatchId() == null || command.snapshotVersion() < 1
        || command.items() == null) {
      throw new SyncInvalidException("SYNC_BATCH_INVALID");
    }
  }

  private static void validateItem(SyncItem item) {
    if (item == null || item.resourceType() == null || item.resourceId() == null
        || item.courseCohortId() == null || item.sourceVersion() < 1) {
      throw new SyncInvalidException("REQUIRED_RESOURCE_PAYLOAD_INVALID");
    }
  }

  /** Inconsistent snapshot that must not produce partial effects. */
  public static class SyncInvalidException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message short error code */
    public SyncInvalidException(String message) {
      super(message);
    }
  }

  /** Same version with divergent payload. */
  public static class VersionConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message short error code */
    public VersionConflictException(String message) {
      super(message);
    }
  }

  /** @param resourceType resource kind
   * @param resourceId external resource identity
   * @param courseCohortId course cohort identity
   * @param sourceActive source activity flag
   * @param requiresCalibration calibration requirement flag
   * @param sourceVersion source version */
  public record SyncItem(RequiredResource.ResourceType resourceType, UUID resourceId,
      UUID courseCohortId, boolean sourceActive, boolean requiresCalibration, long sourceVersion) { }

  /** Snapshot command.
   * @param syncBatchId batch identity
   * @param snapshotVersion monotonically increasing snapshot version
   * @param items registered resources
   * @param requestId request correlation id
   * @param traceparent W3C trace context
   */
  public record SyncCommand(UUID syncBatchId, long snapshotVersion, List<SyncItem> items,
      String requestId, String traceparent) { }
}
