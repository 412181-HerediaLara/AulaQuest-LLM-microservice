package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Contrato: lo que {@link ModerationReversalListener} consume y valida tiene que coincidir con
 * {@code docs/contracts/llm-service.asyncapi.yaml} (contrato de moderación §5.3). Falla si el YAML
 * o el consumidor cambian el tópico, el productor, el tipo o los campos obligatorios por separado.
 */
class ModerationReversalAsyncApiContractTest {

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
  void theConsumedChannelAndOperationAreDeclared() throws IOException {
    Map<String, Object> root = root();
    Map<String, Object> channel = map(map(root, "channels"), KafkaTopics.CHAT_EVENTS);
    assertThat(channel.get("address")).isEqualTo(KafkaTopics.CHAT_EVENTS);

    Map<String, Object> operation = map(map(root, "operations"), "consumeModerationDecisionReversed");
    assertThat(operation.get("action")).isEqualTo("receive");
    assertThat(operation.get("x-implementation-status")).isEqualTo("implemented");
    assertThat(operation.get("x-message-key")).isEqualTo("message_id");
    assertThat(map(operation, "channel").get("$ref")).isEqualTo("#/channels/" + KafkaTopics.CHAT_EVENTS);
  }

  @Test
  @SuppressWarnings("unchecked")
  void thePayloadTheListenerRequiresIsTheOneTheContractRequires() throws IOException {
    Map<String, Object> schema =
        map(map(map(root(), "components"), "schemas"), "ModerationDecisionReversedEvent");
    Map<String, Object> properties =
        map(((List<Map<String, Object>>) schema.get("allOf")).get(1), "properties");

    assertThat(map(properties, "event_type").get("const"))
        .isEqualTo(ModerationReversalListener.REVERSED);
    assertThat(map(properties, "producer").get("const"))
        .isEqualTo(ModerationReversalListener.CHAT_PRODUCER);
    Map<String, Object> payload = map(properties, "payload");
    assertThat((List<String>) payload.get("required"))
        .containsExactlyInAnyOrder("message_id", "decision_id", "reversed_at");
    assertThat(map(payload, "properties").keySet())
        .containsExactlyInAnyOrder("message_id", "decision_id", "reversed_at");
  }
}
