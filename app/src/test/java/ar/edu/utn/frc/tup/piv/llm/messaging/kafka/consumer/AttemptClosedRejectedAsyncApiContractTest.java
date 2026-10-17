package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Contrato: lo que encola {@link AttemptClosedRejectionNotifier} coincide con
 * {@code ATTEMPT_CLOSED_REJECTED} en {@code docs/contracts/llm-service.asyncapi.yaml}. */
class AttemptClosedRejectedAsyncApiContractTest {

  private static final Path CONTRACT = findContract();

  private static Path findContract() {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      Path candidate = dir.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
      if (Files.exists(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("No se encontró docs/contracts/llm-service.asyncapi.yaml");
  }

  private static Map<String, Object> root() throws IOException {
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      return new Yaml().load(in);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Map<String, Object> parent, String key) {
    Map<String, Object> child = (Map<String, Object>) parent.get(key);
    assertThat(child).as("%s declarado en el AsyncAPI", key).isNotNull();
    return child;
  }

  @Test
  void thePublishOperationAndMessageAreDeclaredOnLlmEvents() throws IOException {
    Map<String, Object> root = root();
    Map<String, Object> operation = map(map(root, "operations"), "publishAttemptClosedRejected");
    assertThat(operation.get("action")).isEqualTo("send");
    assertThat(operation.get("x-implementation-status")).isEqualTo("implemented");
    assertThat(map(operation, "channel").get("$ref"))
        .isEqualTo("#/channels/" + KafkaTopics.LLM_EVENTS);
    Map<String, Object> messages =
        map(map(map(root, "channels"), KafkaTopics.LLM_EVENTS), "messages");
    assertThat(map(messages, "attemptClosedRejected").get("$ref"))
        .isEqualTo("#/components/messages/AttemptClosedRejected");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theWirePayloadAndTheReasonCodesAreTheOnesOfTheContract() throws IOException {
    Map<String, Object> schema =
        map(map(map(root(), "components"), "schemas"), "AttemptClosedRejectedEvent");
    Map<String, Object> properties =
        map(((List<Map<String, Object>>) schema.get("allOf")).get(1), "properties");
    assertThat(map(properties, "event_type").get("const"))
        .isEqualTo(AttemptClosedRejectionNotifier.ATTEMPT_CLOSED_REJECTED);
    Map<String, Object> payload = map(properties, "payload");
    assertThat((List<String>) payload.get("required"))
        .containsExactlyInAnyOrder("reason_code", "reason");

    AttemptClosedRejected sample =
        AttemptClosedRejected.of(
            AttemptClosedRejection.INVALID_PAYLOAD,
            new AttemptClosedRejected.RejectedIds(UUID.randomUUID(), null, null));
    JsonNode wire =
        EventOutboxRepository.snakeCasePayloadMapper(new ObjectMapper()).valueToTree(sample);
    List<String> wireFields = new ArrayList<>();
    wire.fieldNames().forEachRemaining(wireFields::add);
    Map<String, Object> declared = map(payload, "properties");
    assertThat(declared.keySet()).containsExactlyInAnyOrderElementsOf(wireFields);
    assertThat((List<String>) map(declared, "reason_code").get("enum"))
        .containsExactlyElementsOf(
            Arrays.stream(AttemptClosedRejection.values()).map(Enum::name).toList());
  }
}
