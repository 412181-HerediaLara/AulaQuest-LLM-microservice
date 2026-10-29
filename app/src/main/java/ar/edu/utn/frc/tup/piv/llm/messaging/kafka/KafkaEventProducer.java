package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.Optional;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** Productor Kafka reutilizable (CA1 de LLM-EP01-H07): encola vía {@link
 * #enqueue} en la misma transacción de negocio, con el X-Request-Id y un
 * traceparent W3C hijo de la operación en curso (request o evento consumido).
 * {@link EventOutboxRelay} publica luego de forma asíncrona. Nadie debe llamar
 * a {@code KafkaTemplate#send} directo: siempre por acá, para no perder
 * atomicidad entre estado y evento. */
@Component
public class KafkaEventProducer {

  /** Valor de {@code producer} según contratos-kafka §2 (Tema 07). */
  static final String DEFAULT_PRODUCER = "tema-07-llm-service";

  /** Correlación determinística para hechos originados fuera de una request HTTP. */
  private static final CorrelationFactory CORRELATIONS = new CorrelationFactory();

  /** Destino de los eventos encolados para publicación asíncrona. */
  private final EventOutboxRepository outboxRepository;
  /** Identificador `tema-XX-service-name` usado como {@code producer}. */
  private final String producerId;

  /** @param outboxRepositoryParam repositorio del outbox donde se encolan
   * @param environment usado para resolver {@code llm.kafka.producer} */
  public KafkaEventProducer(
      EventOutboxRepository outboxRepositoryParam,
      org.springframework.core.env.Environment environment) {
    this.outboxRepository = outboxRepositoryParam;
    this.producerId = environment.getProperty("llm.kafka.producer", DEFAULT_PRODUCER);
  }

  /** @param topic topic por dominio (ver {@link KafkaTopics})
   * @param messageKey Kafka Message Key del dominio (KAFKA_EVENT_STANDARD.md
   * @param eventType hecho del dominio en MAYÚSCULAS_CON_GUION_BAJO (§3)
   * @param payload datos específicos del evento (serializados como JSON)
   * @param <T> tipo del payload del evento
   * @return el identificador generado para el evento encolado */
  public <T> UUID enqueue(String topic, String messageKey, String eventType, T payload) {
    // Events without tenant context go to dead-letter instead of the Kafka outbox.
    return enqueueEnvelope(topic, messageKey, eventType, payload, null).eventId();
  }

  /** @param topic topic por dominio (ver {@link KafkaTopics})
   * @param messageKey Kafka Message Key del dominio
   * @param eventType hecho del dominio en MAYÚSCULAS_CON_GUION_BAJO
   * @param payload datos específicos del evento (serializados como JSON)
   * @param courseId curso del agregado: su dueña es la organización del evento
   * @return el identificador generado para el evento encolado */
  public UUID enqueueForCourse(
      String topic, String messageKey, String eventType, Object payload, Object courseId) {
    return enqueueCourseEnvelope(topic, messageKey, eventType, payload, courseId).eventId();
  }

  /** @param topic topic por dominio (ver {@link KafkaTopics})
   * @param messageKey Kafka Message Key del dominio
   * @param eventType hecho del dominio en MAYÚSCULAS_CON_GUION_BAJO
   * @param payload datos específicos del evento (serializados como JSON)
   * @param <T> tipo del payload del evento
   * @return {@code true} si insertó; {@code false} si era duplicado del índice */
  public <T> boolean enqueueResult(String topic, String messageKey, String eventType, T payload) {
    return enqueueEnvelope(topic, messageKey, eventType, payload, null).inserted();
  }

  /** @param topic topic destino
   * @param messageKey clave de partición
   * @param eventType hecho del dominio
   * @param payload datos del evento
   * @param courseId curso del agregado: su dueña es la organización del evento
   * @return {@code true} si insertó; {@code false} si era duplicado del índice */
  public boolean enqueueResultForCourse(
      String topic, String messageKey, String eventType, Object payload, Object courseId) {
    return enqueueCourseEnvelope(topic, messageKey, eventType, payload, courseId).inserted();
  }

  /** @param topic topic destino
   * @param messageKey clave de partición
   * @param eventType hecho del dominio
   * @param payload datos del evento
   * @param organizationId organization owner; null events are sent to dead-letter
   * @return el id generado y si la fila se insertó */
  private Enqueued enqueueEnvelope(
      String topic, String messageKey, String eventType, Object payload, UUID organizationId) {
    return persistEnvelope(topic, messageKey,
        envelope(eventType, payload, organizationId));
  }

  private Enqueued enqueueCourseEnvelope(
      String topic, String messageKey, String eventType, Object payload, Object courseId) {
    Optional<UUID> organizationId = outboxRepository.findOrganizationOfCourse(courseId);
    EventEnvelope envelope = envelope(eventType, payload, organizationId.orElse(null));
    if (organizationId.isEmpty()) {
      outboxRepository.deadLetterMissingOrganization(topic, messageKey, envelope);
      return new Enqueued(envelope.eventId(), false);
    }
    return persistEnvelope(topic, messageKey, envelope);
  }

  private EventEnvelope envelope(String eventType, Object payload, UUID organizationId) {
    return new EventEnvelope(
        UUID.randomUUID(), eventType, OffsetDateTime.now(), producerId, payload, organizationId);
  }

  private Enqueued persistEnvelope(
      String topic, String messageKey, EventEnvelope envelope) {
    if (envelope.organizationId() == null) {
      outboxRepository.deadLetterMissingOrganization(topic, messageKey, envelope);
      return new Enqueued(envelope.eventId(), false);
    }
    boolean inserted =
        outboxRepository.insert(
            envelope, topic, messageKey, requestId(envelope.eventId()), traceparent(envelope.eventId()));
    return new Enqueued(envelope.eventId(), inserted);
  }

  /** @param eventId identificador generado para el evento
   * @param inserted si la fila se insertó (no era duplicado del índice) */
  private record Enqueued(UUID eventId, boolean inserted) { }

  /** @param eventType tipo del evento buscado
   * @param messageKey clave de partición del mensaje
   * @return si ya se encoló un evento de ese tipo con esa clave */
  public boolean alreadyEnqueued(String eventType, String messageKey) {
    return outboxRepository.exists(eventType, messageKey);
  }

  /** @param eventId identidad del hecho, usada si no hay request vigente
   * @return el request id de la operación en curso si es válido, o el del hecho */
  private static String requestId(UUID eventId) {
    String current = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    return TraceContext.isValidRequestId(current) ? current : eventId.toString();
  }

  /** @param eventId identidad del hecho, usada si no hay traza vigente
   * @return un traceparent hijo del vigente, o uno derivado del hecho */
  private static String traceparent(UUID eventId) {
    String current = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    return CORRELATIONS.isValidTraceparent(current)
        ? TraceContext.childOf(current) : CorrelationFactory.deriveTraceparent(eventId);
  }
}
