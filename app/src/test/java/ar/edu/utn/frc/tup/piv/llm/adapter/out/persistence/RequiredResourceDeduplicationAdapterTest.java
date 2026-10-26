package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.KafkaConsumedEventsRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.RequiredResourceKafkaConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequiredResourceDeduplicationAdapterTest {
  private final KafkaConsumedEventsRepository repository =
      mock(KafkaConsumedEventsRepository.class);
  private final RequiredResourceDeduplicationAdapter adapter =
      new RequiredResourceDeduplicationAdapter(
          repository, new RequiredResourceKafkaConfiguration.Properties("courses-topic", null));

  @Test
  void delegatesConfiguredTopicAndConsumerGroup() {
    UUID eventId = UUID.randomUUID();
    when(repository.tryReserve(
        eq(eventId), eq("courses-topic"), eq("EVT"), eq("llm-required-resources")))
        .thenReturn(true);

    assertThat(adapter.reserve(eventId, "EVT")).isTrue();
    verify(repository).tryReserve(eventId, "courses-topic", "EVT", "llm-required-resources");
  }
}
