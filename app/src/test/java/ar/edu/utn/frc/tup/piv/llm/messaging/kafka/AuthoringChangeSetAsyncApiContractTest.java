package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Contract: what {@link AuthoringChangeSetStatusPayload} puts on the wire is what
 * {@code AUTHORING_CHANGESET_READY} and {@code AUTHORING_CHANGESET_FAILED} declare in
 * {@code docs/contracts/llm-service.asyncapi.yaml}. */
class AuthoringChangeSetAsyncApiContractTest {

  private static final Path CONTRACT = findContract();

  private static Path findContract() {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      Path candidate = dir.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
      if (Files.exists(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("docs/contracts/llm-service.asyncapi.yaml not found");
  }

  private static Map<String, Object> root() throws IOException {
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      return new Yaml().load(in);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Map<String, Object> parent, String key) {
    Map<String, Object> child = (Map<String, Object>) parent.get(key);
    assertThat(child).as("%s declared in the AsyncAPI", key).isNotNull();
    return child;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> payloadSchema(String schema) throws IOException {
    Map<String, Object> declared = map(map(map(root(), "components"), "schemas"), schema);
    return map(map(((List<Map<String, Object>>) declared.get("allOf")).get(1), "properties"), "payload");
  }

  private static List<String> fields(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  @Test
  void theOperationAndBothMessagesAreDeclaredAndImplementedOnLlmEvents() throws IOException {
    Map<String, Object> root = root();
    Map<String, Object> operation = map(map(root, "operations"), "publishAuthoringChangeSetStatus");
    assertThat(operation.get("action")).isEqualTo("send");
    assertThat(operation.get("x-implementation-status")).isEqualTo("implemented");
    assertThat(operation.get("x-message-key")).isEqualTo("request_id");
    assertThat(map(operation, "channel").get("$ref")).isEqualTo("#/channels/" + KafkaTopics.LLM_EVENTS);

    Map<String, Object> messages = map(map(map(root, "channels"), KafkaTopics.LLM_EVENTS), "messages");
    assertThat(map(messages, "authoringChangeSetReady").get("$ref"))
        .isEqualTo("#/components/messages/AuthoringChangeSetReady");
    assertThat(map(messages, "authoringChangeSetFailed").get("$ref"))
        .isEqualTo("#/components/messages/AuthoringChangeSetFailed");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theReadyPayloadMatchesTheContract() throws IOException {
    UUID id = UUID.randomUUID();
    var sample =
        new AuthoringChangeSetStatusPayload(
            id, UUID.randomUUID(), UUID.randomUUID(), AuthoringChangeSetStatusPayload.READY, null, "a".repeat(64));

    Map<String, Object> schema = payloadSchema("AuthoringChangeSetReadyEvent");

    assertThat((List<String>) schema.get("required"))
        .containsExactlyInAnyOrder(
            "request_id", "course_cohort_id", "challenge_id", "status", "change_set_sha256");
    assertThat(map(map(schema, "properties"), "status").get("const"))
        .isEqualTo(AuthoringChangeSetStatusPayload.READY);
    assertThat(map(map(schema, "properties"), "challenge_id").get("format")).isEqualTo("uuid");
    assertThat(map(map(schema, "properties"), "change_set_sha256").get("pattern")).isEqualTo("^[0-9a-f]{64}$");
    assertThat(map(schema, "properties").keySet())
        .containsExactlyInAnyOrderElementsOf(fields(new ObjectMapper().valueToTree(sample)));
  }

  @Test
  @SuppressWarnings("unchecked")
  void theFailedPayloadMatchesTheContract() throws IOException {
    var sample =
        new AuthoringChangeSetStatusPayload(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            AuthoringChangeSetStatusPayload.FAILED,
            "ATTEMPTS_EXHAUSTED",
            null);

    Map<String, Object> schema = payloadSchema("AuthoringChangeSetFailedEvent");

    assertThat((List<String>) schema.get("required"))
        .containsExactlyInAnyOrder(
            "request_id", "course_cohort_id", "challenge_id", "status", "failure_code");
    assertThat(map(map(schema, "properties"), "status").get("const"))
        .isEqualTo(AuthoringChangeSetStatusPayload.FAILED);
    assertThat(map(schema, "properties").keySet())
        .containsExactlyInAnyOrderElementsOf(fields(new ObjectMapper().valueToTree(sample)));
  }
}
