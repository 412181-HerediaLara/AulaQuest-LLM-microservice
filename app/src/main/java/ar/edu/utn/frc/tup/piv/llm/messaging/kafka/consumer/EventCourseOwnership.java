package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort.Ownership;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Confirms that the event organization owns its course before anything is
 * written. A course with no persisted owner is registered only after Cursos
 * confirms it, so the first event that names a course cannot keep it. With
 * an event without a verifiable owner is rejected and retried or discarded
 * according to the consumer's error policy.
 */
@Component
public class EventCourseOwnership {

  /** Owners of the course cohorts the service has seen. */
  private final CourseOrganizationRegistry registry;
  /** Authoritative owner check against Cursos. */
  private final CourseOwnershipPort ownership;
  /** @param registryParam owners of the course cohorts the service has seen
   * @param ownershipParam authoritative owner check against Cursos */
  @Autowired
  public EventCourseOwnership(
      CourseOrganizationRegistry registryParam, CourseOwnershipPort ownershipParam) {
    this.registry = registryParam;
    this.ownership = ownershipParam;
  }

  /** Confirms the course under the envelope organization or refuses the event.
   * @param envelope event envelope
   * @param courseId course cohort the event is about
   * @return the validated organization of the event
   * @throws MissingOrganizationException if the organization is not the owner
   * @throws OwnershipUnavailableException if Cursos could not confirm the owner */
  public UUID claim(JsonNode envelope, UUID courseId) {
    UUID organizationId = organizationOf(envelope);
    if (organizationId == null) {
      throw new MissingOrganizationException("Event without a valid organization_id");
    }
    if (courseId == null) {
      throw new MissingOrganizationException("Event without a course cohort");
    }
    Optional<UUID> owner = registry.find(courseId);
    if (owner.isPresent()) {
      if (!owner.get().equals(organizationId)) {
        throw new MissingOrganizationException("Event organization_id does not own the course");
      }
      return organizationId;
    }
    Ownership verified = ownership.verify(courseId, organizationId);
    if (verified == Ownership.UNAVAILABLE) {
      throw new OwnershipUnavailableException("Could not verify the course owner");
    }
    if (verified != Ownership.OWNED
        || !organizationId.equals(registry.claim(courseId, organizationId))) {
      throw new MissingOrganizationException("Event organization_id does not own the course");
    }
    return organizationId;
  }

  private static UUID organizationOf(JsonNode envelope) {
    JsonNode node = envelope == null ? null : envelope.get(EventEnvelope.ORGANIZATION_FIELD);
    if (!EnvelopeValidation.hasText(node)) {
      return null;
    }
    try {
      return UUID.fromString(node.asText().trim());
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  /** Raised when an event about a course states no usable organization. */
  public static final class MissingOrganizationException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    /** @param message reason, without identifiers */
    public MissingOrganizationException(String message) {
      super(message);
    }
  }

  /** Raised when Cursos could not confirm the owner and the event must retry. */
  public static final class OwnershipUnavailableException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    /** @param message reason, without identifiers */
    public OwnershipUnavailableException(String message) {
      super(message);
    }
  }
}
