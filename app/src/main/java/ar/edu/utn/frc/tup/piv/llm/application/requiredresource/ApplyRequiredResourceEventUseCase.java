package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceEventData;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies ordered, idempotent events with a single durable reservation. */
@Service
public class ApplyRequiredResourceEventUseCase {
  /** Persistence of the ID-only registry. */
  private final RequiredResourceRegistryPort registry;
  /** Single durable reservation of event identifiers. */
  private final RequiredResourceDeduplicationPort deduplication;

  /** @param registryParam registry persistence
   * @param deduplicationParam event id reservation */
  public ApplyRequiredResourceEventUseCase(
      RequiredResourceRegistryPort registryParam,
      RequiredResourceDeduplicationPort deduplicationParam) {
    this.registry = registryParam;
    this.deduplication = deduplicationParam;
  }

  /** Applies one already validated source event.
   * @param event validated event data
   * @param eventType source event type kept as deduplication metadata
   * @param requestId request correlation id
   * @param traceparent W3C trace context
   * @return outcome of applying the event */
  @Transactional
  public ApplyOutcome execute(
      RequiredResourceEventData event, String eventType, String requestId, String traceparent) {
    validate(event, eventType);
    var current = registry.find(event.resourceType(), event.resourceId(), event.courseCohortId());
    var early = current.flatMap(existing -> classify(existing, event));
    if (early.isPresent()) {
      return early.get();
    }
    if (!deduplication.reserve(event.eventId(), eventType)) {
      return ApplyOutcome.DUPLICATE;
    }
    var now = Instant.now();
    var previous = current.orElse(null);
    var resource = new RequiredResource(
        previous == null ? null : previous.resourceId(), event.resourceType(), event.resourceId(),
        event.courseCohortId(), event.sourceActive(), event.requiresCalibration(),
        event.sourceVersion(), event.eventId(),
        previous == null ? now : previous.registeredAt(), now,
        event.sourceActive() ? null : now, event.sourceActive() ? now : null);
    registry.upsert(resource);
    registry.appendActivity(resource, event.eventId(), requestId, traceparent);
    return ApplyOutcome.APPLIED;
  }

  private static void validate(RequiredResourceEventData event, String eventType) {
    if (event == null || event.eventId() == null || eventType == null || eventType.isBlank()) {
      throw new IllegalArgumentException("REQUIRED_RESOURCE_PAYLOAD_INVALID");
    }
  }

  private static Optional<ApplyOutcome> classify(
      RequiredResource existing, RequiredResourceEventData event) {
    if (event.sourceVersion() < existing.sourceVersion()) {
      return Optional.of(ApplyOutcome.DUPLICATE);
    }
    if (event.sourceVersion() > existing.sourceVersion()) {
      return Optional.empty();
    }
    boolean samePayload = existing.sourceActive() == event.sourceActive()
        && existing.requiresCalibration() == event.requiresCalibration();
    return Optional.of(samePayload ? ApplyOutcome.DUPLICATE : ApplyOutcome.VERSION_CONFLICT);
  }

  /** Outcome of applying one source event. */
  public enum ApplyOutcome {
    /** Effect persisted. */
    APPLIED,
    /** Repeated or out-of-order event, ignored without a new reservation. */
    DUPLICATE,
    /** Same version with divergent payload; must be dead-lettered without retry. */
    VERSION_CONFLICT
  }
}
