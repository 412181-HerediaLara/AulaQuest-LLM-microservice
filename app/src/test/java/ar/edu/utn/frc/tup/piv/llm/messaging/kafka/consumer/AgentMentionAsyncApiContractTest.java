package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionEventService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Contrato: lo que {@link AgentMentionListener} consume y publica coincide con
 * la AsyncAPI 9.19.0. Falla si el YAML o el código cambian por separado un
 * tópico, un productor, un tipo de evento, los lugares o los estados. */
class AgentMentionAsyncApiContractTest {

  private static Map<String, Object> root() throws IOException {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      Path candidate = dir.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
      if (Files.exists(candidate)) {
        try (InputStream in = Files.newInputStream(candidate)) {
          return new Yaml().load(in);
        }
      }
    }
    throw new IllegalStateException("No se encontró docs/contracts/llm-service.asyncapi.yaml");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Map<String, Object> parent, String key) {
    Map<String, Object> child = (Map<String, Object>) parent.get(key);
    assertThat(child).as("%s declarado en el AsyncAPI", key).isNotNull();
    return child;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> eventProperties(Map<String, Object> schemas, String schema) {
    List<Map<String, Object>> allOf = (List<Map<String, Object>>) map(schemas, schema).get("allOf");
    return map(allOf.get(1), "properties");
  }

  @Test
  void theTwoMentionsAreConsumedFromTheirTopicsAndTheResultGoesToLlmEvents() throws IOException {
    Map<String, Object> root = root();
    Map<String, Object> operations = map(root, "operations");
    assertThat(map(map(operations, "consumeChatAgentMentioned"), "channel").get("$ref"))
        .isEqualTo("#/channels/" + KafkaTopics.CHAT_EVENTS);
    assertThat(map(map(operations, "consumeCommunityAgentMentioned"), "channel").get("$ref"))
        .isEqualTo("#/channels/" + KafkaTopics.COMMUNITY_EVENTS);
    assertThat(map(map(operations, "publishAgentMentionResolved"), "channel").get("$ref"))
        .isEqualTo("#/channels/" + KafkaTopics.LLM_EVENTS);
    assertThat(map(map(root, "channels"), KafkaTopics.COMMUNITY_EVENTS).get("address"))
        .isEqualTo(KafkaTopics.COMMUNITY_EVENTS);
  }

  @Test
  @SuppressWarnings("unchecked")
  void eventTypesProducersPlacesAndStatusesMatchTheCode() throws IOException {
    Map<String, Object> schemas = map(map(root(), "components"), "schemas");
    Map<String, Object> chat = eventProperties(schemas, "ChatAgentMentionedEvent");
    assertThat(map(chat, "event_type").get("const")).isEqualTo(AgentMentionListener.CHAT_MENTIONED);
    assertThat(map(chat, "producer").get("const")).isEqualTo(AgentMentionListener.CHAT_PRODUCER);
    Map<String, Object> community = eventProperties(schemas, "CommunityAgentMentionedEvent");
    assertThat(map(community, "event_type").get("const")).isEqualTo(AgentMentionListener.COMMUNITY_MENTIONED);
    assertThat(map(community, "producer").get("const")).isEqualTo(AgentMentionListener.COMMUNITY_PRODUCER);

    Map<String, Object> mention = map(map(schemas, "AgentMentionPayload"), "properties");
    assertThat((List<String>) map(mention, "context_type").get("enum")).isEqualTo(MentionContext.TYPES);
    assertThat(map(mention, "text").get("maxLength")).isEqualTo(AgentMentionEventParser.TEXT_MAX_CHARS);
    assertThat(map(mention, "context_id").get("maxLength"))
        .isEqualTo(AgentMentionEventParser.CONTEXT_ID_MAX_CHARS);
    assertThat(map(mention, "message_id").get("maxLength"))
        .isEqualTo(AgentMentionEventParser.TRIGGER_MESSAGE_ID_MAX_CHARS);
    assertThat(map(mention, "sender_role").get("maxLength"))
        .isEqualTo(AgentMentionEventParser.SENDER_ROLE_MAX_CHARS);
    assertThat((List<String>) map(schemas, "AgentMentionPayload").get("required"))
        .contains("sender_role", "context_id", "message_id");

    Map<String, Object> resolved = eventProperties(schemas, "AgentMentionResolvedEvent");
    assertThat(map(resolved, "event_type").get("const")).isEqualTo(AgentMentionListener.RESOLVED);
    Map<String, Object> payload = map(map(resolved, "payload"), "properties");
    assertThat(payload).containsKey("reason_code");
    assertThat((List<String>) map(payload, "reason_code").get("type")).containsExactly("string", "null");
    assertThat((List<String>) map(resolved, "payload").get("required")).doesNotContain("reason_code");
    assertThat((List<String>) map(payload, "status").get("enum"))
        .containsExactlyInAnyOrderElementsOf(
            Arrays.stream(AgentMentionEventService.Status.values()).map(Enum::name).toList());
    Map<String, Object> citation = map(map(map(payload, "citations"), "items"), "properties");
    assertThat(map(citation, "excerpt").get("maxLength")).isEqualTo(AgentMentionListener.EXCERPT_MAX_CHARS);
    // Extensión aditiva del SDD 09: tipo de página y similitud cruda de la cita.
    assertThat((List<String>) map(citation, "page_type").get("type")).containsExactly("string", "null");
    assertThat((List<String>) map(citation, "similarity").get("type")).containsExactly("number", "null");
    Map<String, Object> citationItems = map(map(payload, "citations"), "items");
    assertThat((List<String>) citationItems.get("required"))
        .doesNotContain("page_type", "similarity");
    assertThat(map(payload, "reply_text").get("maxLength"))
        .isEqualTo(AgentMentionListener.REPLY_TEXT_MAX_CHARS);
    assertThat((List<String>) map(resolved, "payload").get("required"))
        .contains("request_id", "context_type", "context_id", "message_id", "citations");
  }
}
