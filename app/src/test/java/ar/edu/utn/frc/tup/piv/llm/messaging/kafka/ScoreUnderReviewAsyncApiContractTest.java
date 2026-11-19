package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreUnderReview;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Contrato: lo que encola el evaluador al retener una nota coincide con {@code SCORE_UNDER_REVIEW} en
 * {@code docs/contracts/llm-service.asyncapi.yaml}. */
class ScoreUnderReviewAsyncApiContractTest {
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
  void theDocumentHasNoDuplicatedKeysAndScoreCalculatedExplainsWhatItsScoreIs() throws IOException {
    var options = new org.yaml.snakeyaml.LoaderOptions();
    options.setAllowDuplicateKeys(false);
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      // Un validador estricto rechaza una clave repetida (publishScoreUnderReview estaba dos veces).
      assertThat(new Yaml(options).<Object>load(in)).isNotNull();
    }
    Map<String, Object> components = map(root(), "components");
    Map<String, Object> schema = map(map(components, "schemas"), "ScoreCalculatedEvent");
    assertThat(schema.get("description").toString())
        .contains("USO DE IA").contains("Desafíos Prácticos").contains("Motor");
  }

  @Test
  void theOperationAndTheMessageAreDeclaredOnLlmEvents() throws IOException {
    Map<String, Object> root = root();
    Map<String, Object> operation = map(map(root, "operations"), "publishScoreUnderReview");
    assertThat(operation.get("action")).isEqualTo("send");
    assertThat(operation.get("x-implementation-status")).isEqualTo("implemented");
    assertThat(map(operation, "channel").get("$ref")).isEqualTo("#/channels/" + KafkaTopics.LLM_EVENTS);
    Map<String, Object> messages = map(map(map(root, "channels"), KafkaTopics.LLM_EVENTS), "messages");
    assertThat(map(messages, "scoreUnderReview").get("$ref")).isEqualTo("#/components/messages/ScoreUnderReview");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theWirePayloadHasExactlyTheFieldsOfTheContractAndTheEventType() throws IOException {
    Map<String, Object> schema = map(map(map(root(), "components"), "schemas"), "ScoreUnderReviewEvent");
    Map<String, Object> properties = map(((List<Map<String, Object>>) schema.get("allOf")).get(1), "properties");
    assertThat(map(properties, "event_type").get("const")).isEqualTo(AttemptEvaluationService.SCORE_UNDER_REVIEW);
    Map<String, Object> payload = map(properties, "payload");
    Map<String, Object> declared = map(payload, "properties");
    assertThat((List<String>) payload.get("required")).containsExactlyInAnyOrderElementsOf(declared.keySet());

    ObjectMapper wire = EventOutboxRepository.snakeCasePayloadMapper(new ObjectMapper());
    JsonNode sent = wire.valueToTree(new ScoreUnderReview(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), "2026-11-19T20:00:00Z"));
    assertThat(sent.fieldNames()).toIterable().containsExactlyInAnyOrderElementsOf(declared.keySet());
  }
}
