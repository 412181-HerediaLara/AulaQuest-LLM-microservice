package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;

/** La flag apagada deja el consumidor de invalidación detenido. */
@SpringBootTest(properties = {"llm.kafka.enabled=true", "llm.courses.ai-enabled-events.enabled=false",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"})
@EmbeddedKafka(partitions = 1, topics = "courses.events")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseAiToggledDisabledIT extends AbstractIntegrationIT {
  @Autowired private KafkaListenerEndpointRegistry registry;

  @Test
  void listenerIsStoppedWhenFlagIsDisabled() {
    var containers = registry.getListenerContainers().stream()
        .filter(c -> "tema-07-llm-service-ai-cache-group".equals(c.getGroupId())).toList();
    assertThat(containers).hasSize(1);
    assertThat(containers.get(0).isRunning()).isFalse();
  }
}
