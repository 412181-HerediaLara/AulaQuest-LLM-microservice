package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.yaml.snakeyaml.Yaml;

/** El aviso de estado terminal de una inferencia: qué se encola y que lo que
 * viaja es lo que declara {@code docs/contracts/llm-service.asyncapi.yaml}. */
class InferenceStatusEventsTest {
  private static final InferenceKey KEY =
      new InferenceKey("practical-challenge-service", UUID.randomUUID(), UUID.randomUUID());
  private static final InferenceOperation.Payload PAYLOAD =
      new InferenceOperation.Payload("Evaluá.", "x", "{\"type\":\"object\"}", BigDecimal.ONE);
  private final ObjectMapper mapper = new ObjectMapper();

  private static InferenceOperation failed() {
    return InferenceOperation.accepted(KEY, "h", PAYLOAD).dispatched()
        .failed(new Detail(null, FailureReason.PROVIDER_ERROR, null, List.of(), null, "HTTP 502"),
            InferenceCost.NONE);
  }

  private static Path contract() {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      Path candidate = dir.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
      if (Files.exists(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("docs/contracts/llm-service.asyncapi.yaml not found");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Map<String, Object> parent, String key) {
    Map<String, Object> child = (Map<String, Object>) parent.get(key);
    assertThat(child).as("%s declared in the AsyncAPI", key).isNotNull();
    return child;
  }

  private static Map<String, Object> root() throws IOException {
    try (InputStream in = Files.newInputStream(contract())) {
      return new Yaml().load(in);
    }
  }

  @Test
  void aTerminalOperationIsEnqueuedOnLlmEventsKeyedByItsInferenceId() {
    var events = mock(KafkaEventProducer.class);
    var payload = ArgumentCaptor.forClass(Object.class);

    new InferenceStatusEvents(events).announce(failed(), "attempt-1");

    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), eq(KEY.inferenceId().toString()),
        eq("INFERENCE_FAILED"), payload.capture(), eq(KEY.courseCohortId()));
    JsonNode wire = mapper.valueToTree(payload.getValue());
    assertThat(wire.path("status").asText()).isEqualTo("FAILED");
    assertThat(wire.path("failure_code").asText()).isEqualTo("PROVIDER_ERROR");
    assertThat(wire.path("external_reference").asText()).isEqualTo("attempt-1");
    assertThat(wire.toString()).doesNotContain("HTTP 502");
  }

  @Test
  void aCancelledOperationCarriesNeitherFailureCodeNorReference() {
    var cancelled = InferenceOperation.accepted(KEY, "h", PAYLOAD).cancelled();

    var payload = InferenceStatusPayload.of(cancelled, null);

    assertThat(payload.eventType()).isEqualTo("INFERENCE_CANCELLED");
    JsonNode wire = mapper.valueToTree(payload);
    assertThat(wire.has("failure_code")).isFalse();
    assertThat(wire.has("external_reference")).isFalse();
  }

  @Test
  @SuppressWarnings("unchecked")
  void theOperationTheMessageAndThePayloadMatchTheContract() throws IOException {
    Map<String, Object> root = root();
    Map<String, Object> operation = map(map(root, "operations"), "publishInferenceStatus");
    assertThat(operation.get("action")).isEqualTo("send");
    assertThat(operation.get("x-implementation-status")).isEqualTo("implemented");
    assertThat(operation.get("x-message-key")).isEqualTo("inference_id");
    assertThat(map(operation, "channel").get("$ref")).isEqualTo("#/channels/" + KafkaTopics.LLM_EVENTS);
    Map<String, Object> messages = map(map(map(root, "channels"), KafkaTopics.LLM_EVENTS), "messages");
    assertThat(map(messages, "inferenceStatusChanged").get("$ref"))
        .isEqualTo("#/components/messages/InferenceStatusChanged");

    Map<String, Object> declared = map(map(map(root, "components"), "schemas"), "InferenceStatusEvent");
    Map<String, Object> properties = map(((List<Map<String, Object>>) declared.get("allOf")).get(1), "properties");
    Map<String, Object> schema = map(properties, "payload");
    var sample = InferenceStatusPayload.of(failed(), "attempt-1");
    List<String> sent = new ArrayList<>();
    mapper.valueToTree(sample).fieldNames().forEachRemaining(sent::add);

    assertThat(map(schema, "properties").keySet()).containsExactlyInAnyOrderElementsOf(sent);
    assertThat((List<String>) schema.get("required"))
        .containsExactlyInAnyOrder("inference_id", "course_cohort_id", "caller_service", "status");
    assertThat((List<String>) map(properties, "event_type").get("enum"))
        .containsExactlyInAnyOrder("INFERENCE_COMPLETED", "INFERENCE_FAILED", "INFERENCE_CANCELLED")
        .contains(sample.eventType());
    assertThat((List<String>) map(map(schema, "properties"), "status").get("enum"))
        .containsExactlyInAnyOrder("COMPLETED", "FAILED", "CANCELLED");
  }
}
