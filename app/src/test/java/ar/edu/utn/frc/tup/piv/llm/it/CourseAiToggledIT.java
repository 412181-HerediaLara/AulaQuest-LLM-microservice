package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.GatewayCourseAiEnabledClient;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.CourseMaterialListener;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Comprueba la entrega independiente del evento de invalidación y del material. */
@SpringBootTest(properties = {"llm.kafka.enabled=true", "llm.courses.ai-enabled-events.enabled=true",
    "llm.courses.ai-enabled-cache-ttl-seconds=3600",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"})
@EmbeddedKafka(partitions = 1, topics = "courses.events")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseAiToggledIT extends AbstractIntegrationIT {
  private static final UUID COHORT = UUID.randomUUID();
  private static final AtomicInteger REQUESTS = new AtomicInteger();
  static {
    COURSES_STUB.createContext("/api/course/course-cohorts/" + COHORT, exchange -> {
      int count = REQUESTS.incrementAndGet();
      byte[] body = ("{\"ai_enabled\":" + (count == 1) + "}").getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
  }

  @Autowired private GatewayCourseAiEnabledClient client;
  @Autowired private EmbeddedKafkaBroker broker;
  @Autowired private KafkaListenerEndpointRegistry registry;
  @MockitoSpyBean private CourseMaterialListener materialListener;

  @Test
  void toggleEvictsCacheAndMaterialStillReachesItsOwnConsumer() throws Exception {
    for (MessageListenerContainer container : registry.getListenerContainers()) {
      if ("tema-07-llm-service-ai-cache-group".equals(container.getGroupId())
          || "tema-07-llm-service-group".equals(container.getGroupId())) {
        ContainerTestUtils.waitForAssignment(container, 1);
      }
    }
    UUID cohort = COHORT;
    assertThat(client.findAiEnabled(cohort)).contains(true);
    assertThat(client.findAiEnabled(cohort)).contains(true);
    UUID eventId = UUID.randomUUID();
    String eventType = "COURSE_COHORT_AI_TOGGLED";
    String event = "{\"event_id\":\"" + eventId
        + "\",\"event_type\":\"" + eventType + "\",\"event_version\":1,"
        + "\"timestamp\":\"2026-10-31T12:00:00Z\",\"producer\":\"tema-02-courses-service\","
        + "\"organization_id\":\"" + UUID.randomUUID() + "\","
        + "\"payload\":{\"course_cohort_id\":\"" + cohort
        + "\",\"ai_enabled\":false,\"changed_at\":\"2026-10-31T12:00:00Z\"}}";
    send(cohort, event, eventId, eventType);
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (client.findAiEnabled(cohort).orElse(true) && System.nanoTime() < deadline) {
      Thread.sleep(25);
    }
    assertThat(client.findAiEnabled(cohort)).contains(false);
    assertThat(REQUESTS.get()).isEqualTo(2);
    String material = "{\"event_type\":\"COURSE_MATERIAL_PUBLISHED\"}";
    send(cohort, material, UUID.randomUUID(), "COURSE_MATERIAL_PUBLISHED");
    verify(materialListener, timeout(30000)).onMessage(eq(material), eq(cohort.toString()), any());
  }

  private void send(UUID cohort, String body, UUID eventId, String eventType) throws Exception {
    ProducerRecord<String, String> record = new ProducerRecord<>("courses.events", cohort.toString(), body);
    record.headers().add("eventId", eventId.toString().getBytes(StandardCharsets.UTF_8));
    record.headers().add("eventType", eventType.getBytes(StandardCharsets.UTF_8));
    record.headers().add("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
        .getBytes(StandardCharsets.UTF_8));
    record.headers().add("X-Request-Id", "req-it".getBytes(StandardCharsets.UTF_8));
    Map<String, Object> properties = KafkaTestUtils.producerProps(broker);
    properties.put("key.serializer", org.apache.kafka.common.serialization.StringSerializer.class);
    try (KafkaProducer<String, String> producer = new KafkaProducer<>(properties)) {
      producer.send(record).get(30, TimeUnit.SECONDS);
    }
  }
}
