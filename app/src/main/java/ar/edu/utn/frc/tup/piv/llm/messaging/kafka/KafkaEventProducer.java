package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** Productor Kafka reutilizable (CA1 de LLM-EP01-H07): encola vía {@link
 * #enqueue} dentro de la misma transacción de negocio, con correlación
 * (requestId/traceId del MDC); {@link EventOutboxRelay} publica luego de
 * forma asíncrona. Nadie debe llamar a {@code KafkaTemplate#send} directo:
 * siempre por acá, para no perder atomicidad entre estado y evento. */
@Component
public class KafkaEventProducer {

  /** Destino de los eventos encolados para publicación asíncrona. */
  private final EventOutboxRepository outboxRepository;
  /** Nombre de este microservicio, usado como {@code producer}. */
  private final String producerId;

  /** @param outboxRepositoryParam repositorio del outbox donde se encolan
   * @param environment usado para resolver el nombre de este microservicio */
  public KafkaEventProducer(
      EventOutboxRepository outboxRepositoryParam,
      org.springframework.core.env.Environment environment) {
    this.outboxRepository = outboxRepositoryParam;
    this.producerId = environment.getProperty("spring.application.name", "llm-service");
  }

  /** @param topic topic por dominio (ver {@link KafkaTopics})
   * @param messageKey Kafka Message Key del dominio (KAFKA_EVENT_STANDARD.md
   * @param eventType hecho del dominio en MAYÚSCULAS_CON_GUION_BAJO (§3)
   * @param payload datos específicos del evento (serializados como JSON)
   * @param <T> tipo del payload del evento
   * @return el identificador generado para el evento encolado */
  public <T> UUID enqueue(String topic, String messageKey, String eventType, T payload) {
    UUID eventId = UUID.randomUUID();
    EventEnvelope<T> envelope =
        new EventEnvelope<>(eventId, eventType, OffsetDateTime.now(), producerId, payload);
    String requestId = MDC.get("requestId");
    String traceId = MDC.get("traceId");
    outboxRepository.insert(envelope, topic, messageKey, requestId, traceId);
    return eventId;
  }
}
