package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Binds the course of an inbound event to the organization stated by its envelope.
 *
 * <p>An event about a course must carry {@code organization_id}; there is no default
 * organization. A missing, malformed or conflicting organization is refused so the consumer
 * retries and dead-letters the event.
 */
@Component
public class EventCourseOwnership {

  /** Owners of the course cohorts the service has seen. */
  private final CourseOrganizationRegistry registry;

  /** @param registryParam owners of the course cohorts the service has seen */
  public EventCourseOwnership(CourseOrganizationRegistry registryParam) {
    this.registry = registryParam;
  }

  /**
   * Registers the course under the envelope organization, or confirms the existing owner.
   *
   * @param envelope event envelope
   * @param courseId course cohort the event is about
   * @throws MissingOrganizationException if the envelope has no valid organization or it
   *     differs from the registered owner of the course
   */
  public void claim(JsonNode envelope, UUID courseId) {
    UUID organizationId = organizationOf(envelope);
    if (organizationId == null) {
      throw new MissingOrganizationException("Event without a valid organization_id");
    }
    if (!organizationId.equals(registry.claim(courseId, organizationId))) {
      throw new MissingOrganizationException("Event organization_id does not own the course");
    }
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
}
