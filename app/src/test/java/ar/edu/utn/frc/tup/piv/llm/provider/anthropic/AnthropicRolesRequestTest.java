package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AnthropicRolesRequestTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String REPLY = "{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}],"
      + "\"usage\":{\"input_tokens\":3,\"output_tokens\":1},\"stop_reason\":\"end_turn\"}";
  private static final InferenceSettings SETTINGS = new InferenceSettings("test", null, null, null, null, false, 64);

  private static JsonNode send(ProviderInvocation invocation) {
    var captured = new AtomicReference<HttpRequest>();
    var credential = new ProviderCredentialMaterial("anthropic", Map.of(), Map.of("apiKey", "synthetic-key"));
    new AnthropicProviderAdapter(JSON, request -> {
      captured.set(request);
      return REPLY;
    }).invoke(credential, invocation);
    return ProviderRequestBodies.json(captured.get());
  }

  @Test
  void promptPathStillSendsOneUserMessageAndNoSystem() {
    JsonNode body = send(new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1)));

    assertThat(body.path("messages")).hasSize(1);
    assertThat(body.at("/messages/0/role").asText()).isEqualTo("user");
    assertThat(body.at("/messages/0/content").asText()).isEqualTo("hello");
    assertThat(body.has("system")).isFalse();
  }

  @Test
  void aRequestWithoutConversationIsExactlyTheBodyOfDevelopWithoutPromptCaching() throws Exception {
    JsonNode body = send(new ProviderInvocation("m", "rules\n\nhello", SETTINGS, Duration.ofSeconds(1)));

    assertThat(body).isEqualTo(JSON.readTree(
        "{\"model\":\"m\",\"max_tokens\":64,\"messages\":[{\"role\":\"user\",\"content\":\"rules\\n\\nhello\"}]}"));
    assertThat(body.toString()).doesNotContain("cache_control");
  }

  @Test
  void onlyAConversationMarksItsFixedPartForThePromptCache() {
    var invocation = new ProviderInvocation("m", "q", SETTINGS, Duration.ofSeconds(1), null, true, null)
        .withConversation(List.of(ChatMessage.system("rules"), ChatMessage.user("q")), List.of());

    assertThat(send(invocation).at("/system/0/cache_control/type").asText()).isEqualTo("ephemeral");
  }

  @Test
  void conversationSendsSystemOutOfBandAndHistoryWithNativeRoles() {
    var conversation = List.of(ChatMessage.system("be brief"), ChatMessage.user("q1"),
        ChatMessage.assistant("a1"), ChatMessage.user("q2"));
    var invocation = new ProviderInvocation("m", "q2", SETTINGS, Duration.ofSeconds(1), null, true, null)
        .withConversation(conversation, List.of());

    JsonNode body = send(invocation);

    assertThat(body.at("/system/0/text").asText()).isEqualTo("be brief");
    assertThat(body.path("messages")).hasSize(3);
    assertThat(body.at("/messages/1/role").asText()).isEqualTo("assistant");
    assertThat(body.at("/messages/1/content").asText()).isEqualTo("a1");
    assertThat(body.at("/messages/2/content").asText()).isEqualTo("q2");
  }
}
