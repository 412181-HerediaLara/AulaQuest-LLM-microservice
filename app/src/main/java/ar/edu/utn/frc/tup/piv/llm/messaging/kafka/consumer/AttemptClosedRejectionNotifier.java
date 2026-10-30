package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.AttemptClosedRejected.RejectedIds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Rechaza un {@code ATTEMPT_CLOSED}: lo deja en dead-letter (sin su contenido)
 * y encola {@code ATTEMPT_CLOSED_REJECTED} en el outbox, en la misma
 * transacción, para que Tema 05 se entere. La correlación sale del MDC. */
@Component
public class AttemptClosedRejectionNotifier {

  /** Tipo del evento que anuncia el rechazo en {@code llm.events}. */
  public static final String ATTEMPT_CLOSED_REJECTED = "ATTEMPT_CLOSED_REJECTED";

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(AttemptClosedRejectionNotifier.class);

  /** Destino de los avisos rechazados. */
  private final DeadLetterPublisher deadLetter;
  /** Encola el evento de rechazo en el outbox. */
  private final KafkaEventProducer events;
  /** Registro de organizaciones dueñas de cursos. */
  private final CourseOrganizationRegistry courseOrganizations;
  /** Modo de alcance multi-organización en vigor. */
  private final OrganizationScopeContext organizationScope;

  /** Constructor para pruebas o entornos sin validación de organización.
   * @param deadLetterParam destino de los avisos rechazados
   * @param eventsParam productor que encola en el outbox */
  public AttemptClosedRejectionNotifier(
      DeadLetterPublisher deadLetterParam, KafkaEventProducer eventsParam) {
    this(deadLetterParam, eventsParam, null, null);
  }

  /** Constructor con soporte de aislamiento multi-organización.
   * @param deadLetterParam destino de los avisos rechazados
   * @param eventsParam productor que encola en el outbox
   * @param courseOrganizationsParam registro de organizaciones de cursos
   * @param organizationScopeParam contexto de multi-organización */
  @Autowired
  public AttemptClosedRejectionNotifier(
      DeadLetterPublisher deadLetterParam,
      KafkaEventProducer eventsParam,
      CourseOrganizationRegistry courseOrganizationsParam,
      OrganizationScopeContext organizationScopeParam) {
    this.deadLetter = deadLetterParam;
    this.events = eventsParam;
    this.courseOrganizations = courseOrganizationsParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Registra el rechazo en dead-letter y encola el aviso en el outbox.
   * @param message aviso rechazado, tal como llegó
   * @param rejection motivo estable que viaja en el evento
   * @param deadLetterReason motivo que se guarda en {@code event_dead_letter} */
  public void reject(
      RejectedMessage message, AttemptClosedRejection rejection, String deadLetterReason) {
    deadLetter.sendRedacted(
        KafkaTopics.LLM_EVENTS, message.key(), message.rawValue(), deadLetterReason);
    RejectedIds ids = ids(message.envelope());
    if (ids.courseCohortId() != null
        && isMultiOrgEnabled()
        && hasNoCourseOwner(ids.courseCohortId())) {
      LOG.warn(
          "Rechazo de ATTEMPT_CLOSED guardado en dead-letter; aviso omitido por falta de"
              + " dueño validado [reasonCode={}, attemptId={}, originalEventId={},"
              + " courseCohortId={}]",
          rejection,
          ids.attemptId(),
          ids.originalEventId(),
          ids.courseCohortId());
      return;
    }
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        messageKey(ids).toString(),
        ATTEMPT_CLOSED_REJECTED,
        AttemptClosedRejected.of(rejection, ids),
        ids.courseCohortId());
    LOG.info(
        "Rechazo de ATTEMPT_CLOSED anunciado [reasonCode={}, attemptId={}, originalEventId={}]",
        rejection,
        ids.attemptId(),
        ids.originalEventId());
  }

  private boolean isMultiOrgEnabled() {
    return organizationScope == null || organizationScope.isMultiOrgEnabled();
  }

  private boolean hasNoCourseOwner(UUID courseCohortId) {
    return courseOrganizations != null && courseOrganizations.find(courseCohortId).isEmpty();
  }

  /** @param envelope envelope leído, o null si el cuerpo no es JSON
   * @return los identificadores que son UUID válidos; el resto, null */
  private static RejectedIds ids(JsonNode envelope) {
    JsonNode root = envelope == null ? MissingNode.getInstance() : envelope;
    JsonNode payload = root.path("payload");
    return new RejectedIds(
        uuidOrNull(payload.get("attempt_id")),
        uuidOrNull(payload.get("course_cohort_id")),
        uuidOrNull(root.get("event_id")));
  }

  /** La key cruda recibida no se reusa: viene de afuera y puede no entrar.
   * @param ids identificadores leídos del aviso
   * @return attempt_id, si no event_id original, si no un UUID nuevo */
  private static UUID messageKey(RejectedIds ids) {
    if (ids.attemptId() != null) {
      return ids.attemptId();
    }
    return ids.originalEventId() != null ? ids.originalEventId() : UUID.randomUUID();
  }

  private static UUID uuidOrNull(JsonNode node) {
    if (node == null || !node.isTextual()) {
      return null;
    }
    try {
      return UUID.fromString(node.asText());
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  /** Aviso rechazado tal como llegó.
   * @param key clave del mensaje Kafka, si viene informada
   * @param rawValue cuerpo crudo; solo se guardan sus metadatos
   * @param envelope envelope leído, o null si el cuerpo no es JSON */
  public record RejectedMessage(String key, String rawValue, JsonNode envelope) { }
}
