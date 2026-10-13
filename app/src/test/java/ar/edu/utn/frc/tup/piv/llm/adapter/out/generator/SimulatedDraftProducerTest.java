package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

class SimulatedDraftProducerTest {

  private static final long NANOS_PER_MILLI = 1_000_000L;

  @Test
  void itIsTheProducerChosenForSimulatedAndMissingProducer() {
    var annotation = SimulatedDraftProducer.class.getAnnotation(ConditionalOnProperty.class);

    assertThat(annotation).isNotNull();
    assertThat(annotation.name()).containsExactly("producer");
    assertThat(annotation.havingValue()).isEqualTo("simulated");
    assertThat(annotation.matchIfMissing()).isTrue();
  }

  @Test
  void withoutDelayItReturnsAtOnce() {
    var producer = new SimulatedDraftProducer(new GenerationJobProperties());

    long start = System.nanoTime();
    producer.produce(GenerationFixtures.request(GenerationStatus.GENERATING, 1));

    assertThat(System.nanoTime() - start).isLessThan(500 * NANOS_PER_MILLI);
  }

  @Test
  void withADelayItWaitsAtLeastThatLong() {
    var properties = new GenerationJobProperties();
    properties.setSimulatedDelay(Duration.ofMillis(50));
    var producer = new SimulatedDraftProducer(properties);

    long start = System.nanoTime();
    producer.produce(GenerationFixtures.request(GenerationStatus.GENERATING, 1));

    assertThat(System.nanoTime() - start).isGreaterThanOrEqualTo(40 * NANOS_PER_MILLI);
  }
}
