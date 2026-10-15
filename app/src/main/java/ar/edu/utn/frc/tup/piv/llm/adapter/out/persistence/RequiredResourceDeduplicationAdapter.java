package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceDeduplicationPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.KafkaConsumedEventsRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.RequiredResourceKafkaConfiguration;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Single durable reservation backed by {@code llm.kafka_consumed_events}. */
@Repository
public class RequiredResourceDeduplicationAdapter implements RequiredResourceDeduplicationPort {
  /** Existing consumed-events DAO shared by every Kafka consumer. */
  private final KafkaConsumedEventsRepository consumedEvents;
  /** Binding that supplies the topic and consumer group metadata. */
  private final RequiredResourceKafkaConfiguration.Properties properties;

  /** @param consumedEventsParam consumed-events DAO
   * @param propertiesParam required-resource kafka binding */
  public RequiredResourceDeduplicationAdapter(
      KafkaConsumedEventsRepository consumedEventsParam,
      RequiredResourceKafkaConfiguration.Properties propertiesParam) {
    this.consumedEvents = consumedEventsParam;
    this.properties = propertiesParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean reserve(UUID eventId, String eventType) {
    return consumedEvents.tryReserve(
        eventId, properties.topic(), eventType, properties.consumerGroup());
  }
}
