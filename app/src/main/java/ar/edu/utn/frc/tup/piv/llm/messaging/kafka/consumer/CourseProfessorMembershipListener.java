package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/** Apaga las activaciones de la key personal de un docente que deja de escribir
 * en el curso: {@code PROFESSOR_UNASSIGNED}, o {@code PROFESSOR_ASSIGNED} con
 * rol de solo lectura. Baja lógica con evento AUTO_DEACTIVATED; repetirlo no
 * registra nada. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class CourseProfessorMembershipListener {
  /** Grupo propio, independiente de los demás consumidores de courses.events. */
  static final String CONSUMER_GROUP = "tema-07-llm-service-membership-group";
  /** Flag de arranque del consumidor. */
  static final String ENABLED_PROPERTY = "${llm.courses.membership-events.enabled:false}";
  /** Evento de baja de un docente. */
  static final String UNASSIGNED = "PROFESSOR_UNASSIGNED";
  /** Evento de alta o cambio de rol de un docente. */
  static final String ASSIGNED = "PROFESSOR_ASSIGNED";
  /** Causa de la baja por desasignación. */
  static final String CAUSE_UNASSIGNED = "PROFESSOR_UNASSIGNED";
  /** Causa de la baja por pasar a solo lectura. */
  static final String CAUSE_READ_ONLY = "PROFESSOR_READ_ONLY";
  /** Roles de solo lectura (contrato de Cursos: PROFESSOR_READ_ONLY). */
  private static final Set<String> READ_ONLY_ROLES = Set.of("PROFESSOR_READ_ONLY", "READ_ONLY");
  /** Logger del consumidor. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseProfessorMembershipListener.class);

  /** Activaciones de la key personal. */
  private final PersonalKeyMembershipPort activations;
  /** Confirma la organización dueña del curso. */
  private final EventCourseOwnership ownership;
  /** Scope de organización del hilo del consumidor. */
  private final OrganizationScopeContext organizationScope;
  /** Destino de eventos inválidos. */
  private final DeadLetterPublisher deadLetters;
  /** Parser del envelope. */
  private final ObjectMapper mapper;

  /** @param activationsParam activaciones de la key personal
   * @param ownershipParam confirma la organización del curso
   * @param organizationScopeParam scope de organización del hilo
   * @param deadLettersParam destino de eventos inválidos
   * @param mapperParam parser del envelope */
  public CourseProfessorMembershipListener(PersonalKeyMembershipPort activationsParam,
      EventCourseOwnership ownershipParam, OrganizationScopeContext organizationScopeParam,
      DeadLetterPublisher deadLettersParam, ObjectMapper mapperParam) {
    this.activations = activationsParam;
    this.ownership = ownershipParam;
    this.organizationScope = organizationScopeParam;
    this.deadLetters = deadLettersParam;
    this.mapper = mapperParam;
  }

  /** @param rawValueParam cuerpo del evento
   * @param keyParam clave Kafka opcional
   * @param headersParam headers de correlación y organización */
  @KafkaListener(topics = KafkaTopics.COURSES_EVENTS, groupId = CONSUMER_GROUP,
      autoStartup = ENABLED_PROPERTY, properties = "auto.offset.reset=latest")
  public void onMessage(@Payload String rawValueParam,
      @Header(value = "kafka_receivedMessageKey", required = false) String keyParam,
      @Headers Map<String, Object> headersParam) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValueParam);
    } catch (Exception malformed) {
      LOG.debug("Evento courses.events con JSON malformado ignorado");
      return;
    }
    String type = envelope == null ? null : envelope.path("event_type").asText(null);
    if (!UNASSIGNED.equals(type) && !ASSIGNED.equals(type)) {
      LOG.debug("Evento courses.events de otro tipo ignorado");
      return;
    }
    String traceparent = EnvelopeValidation.textHeader(headersParam.get(IdentityHeaders.TRACEPARENT));
    String requestId = EnvelopeValidation.textHeader(headersParam.get(IdentityHeaders.REQUEST_ID));
    EnvelopeValidation.Rejection rejection =
        EnvelopeValidation.rejectionReason(envelope, EnvelopeValidation.eventId(envelope), traceparent, requestId);
    String organizationRejection = rejection != null ? null : EnvelopeValidation.organizationRejection(
        envelope, headersParam.get(EventEnvelope.ORGANIZATION_FIELD));
    if (rejection != null || organizationRejection != null) {
      deadLetters.send(KafkaTopics.COURSES_EVENTS, keyParam, rawValueParam,
          rejection != null ? EnvelopeValidation.rejectionMessage(envelope, rejection) : organizationRejection);
      return;
    }
    JsonNode payload = envelope.path("payload");
    UUID course = uuid(payload.path("course_cohort_id"));
    UUID professor = uuid(payload.hasNonNull("professor_id") ? payload.path("professor_id") : payload.path("user_id"));
    if (course == null || professor == null) {
      deadLetters.send(KafkaTopics.COURSES_EVENTS, keyParam, rawValueParam,
          "course_cohort_id o professor_id ausente o no es un UUID válido");
      return;
    }
    String cause = cause(type, payload.path("role").asText(null));
    if (cause == null) {
      return;
    }
    UUID organizationId;
    try {
      organizationId = ownership.claim(envelope, course);
    } catch (EventCourseOwnership.MissingOrganizationException invalid) {
      deadLetters.send(KafkaTopics.COURSES_EVENTS, keyParam, rawValueParam, invalid.getMessage());
      return;
    }
    try (var ignored = organizationScope.bindOrganization(organizationId)) {
      int closed = activations.deactivateByMembership(professor, course, cause);
      LOG.info("Membresía del docente: activaciones desactivadas [course_cohort_id={}, cause={}, count={},"
          + " traceparent={}, X-Request-Id={}]", course, cause, closed, traceparent, requestId);
    }
  }

  private static String cause(String type, String role) {
    if (UNASSIGNED.equals(type)) {
      return CAUSE_UNASSIGNED;
    }
    boolean readOnly = role != null && READ_ONLY_ROLES.contains(role.trim().toUpperCase(Locale.ROOT));
    return readOnly ? CAUSE_READ_ONLY : null;
  }

  private static UUID uuid(JsonNode node) {
    try {
      return UUID.fromString(node.isTextual() ? node.asText().trim() : "");
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }
}
