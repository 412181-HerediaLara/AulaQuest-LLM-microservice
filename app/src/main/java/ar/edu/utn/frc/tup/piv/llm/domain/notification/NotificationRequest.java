package ar.edu.utn.frc.tup.piv.llm.domain.notification;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** @param sourceEventId originating event identifier
 * @param kind safe notification reason
 * @param courseCohortId partition and authorization scope
 * @param recipientId resolved recipient identifier
 * @param role recipient role
 * @param subjectId incident, attempt or clone identifier */
public record NotificationRequest(UUID sourceEventId, Kind kind, UUID courseCohortId,
    UUID recipientId, Role role, UUID subjectId) {

  /** Motivo ciego con el que se descarta un destinatario nulo: la identidad
   * viene del directorio, así que un nulo es un dato permanente inválido y no
   * un fallo pasajero que deba reintentarse. */
  public static final String RECIPIENT_INVALID = "NOTIFICATION_RECIPIENT_INVALID";

  /** Rejects incomplete requests before persistence. El destinatario nulo se
   * marca como error permanente para que el consumidor lo rutee a dead-letter
   * en vez de reintentarlo para siempre. */
  public NotificationRequest {
    Objects.requireNonNull(sourceEventId, "sourceEventId");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(courseCohortId, "courseCohortId");
    if (recipientId == null) {
      throw new PermanentNotificationException(RECIPIENT_INVALID);
    }
    Objects.requireNonNull(role, "role");
    Objects.requireNonNull(subjectId, "subjectId");
  }

  /** Stable across retries and across recipient roles held by the same person.
   * @return notification delivery idempotency key
   */
  public UUID notificationRequestId() {
    String identity = "llm.notification.v1/" + sourceEventId + "/" + courseCohortId
        + "/" + recipientId + "/" + kind + "/" + subjectId;
    return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
  }

  /** Closed set of safe notification reasons. */
  public enum Kind {
    /** Active evaluator unavailable. */
    EVALUATOR_UNAVAILABLE,
    /** Incident recovery verified. */
    EVALUATOR_RECOVERED,
    /** Deferred evaluation needs administrative intervention. */
    SCORE_DEFERRED_RETRY_EXHAUSTED,
    /** Deferred score is available. */
    SCORE_RESOLVED,
    /** A skill requires investigation. */
    SKILL_INCIDENT_OPENED,
    /** Descendant skill requires author review. */
    SKILL_CLONE_REVIEW_REQUIRED
  }

  /** Recipient roles resolved by the authoritative directory. */
  public enum Role {
    /** Platform administration. */
    ADMIN,
    /** Teacher of the affected cohort. */
    TEACHER,
    /** Owner of the evaluated attempt. */
    LEARNER,
    /** Author of a descendant skill. */
    CLONE_AUTHOR
  }
}
