package ar.edu.utn.frc.tup.piv.llm.provider.openai;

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

class OpenAiCompatibleRolesRequestTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String REPLY = "{\"choices\":[{\"message\":{\"content\":\"ok\"},"
      + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":1}}";
  private static final InferenceSettings SETTINGS = new InferenceSettings("test", null, null, null, null, false, 64);

  private static JsonNode send(ProviderInvocation invocation) {
    var captured = new AtomicReference<HttpRequest>();
    var credential = new ProviderCredentialMaterial("openai", Map.of("baseUrl", "https://provider.invalid"),
        Map.of("apiKey", "k"));
    new OpenAiCompatibleProviderAdapter(JSON, request -> {
      captured.set(request);
      return REPLY;
    }).invoke(credential, invocation);
    return ProviderRequestBodies.json(captured.get());
  }

  @Test
  void promptPathStillSendsOneUserMessage() {
    JsonNode body = send(new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1)));

    assertThat(body.path("messages")).hasSize(1);
    assertThat(body.at("/messages/0/role").asText()).isEqualTo("user");
    assertThat(body.at("/messages/0/content").asText()).isEqualTo("hello");
  }

  @Test
  void conversationSendsSystemFirstAndHistoryWithNativeRoles() {
    var conversation = List.of(ChatMessage.system("be brief"), ChatMessage.user("q1"),
        ChatMessage.assistant("a1"), ChatMessage.user("q2"));
    JsonNode body = send(new ProviderInvocation("m", "q2", SETTINGS, Duration.ofSeconds(1), null, true, null)
        .withConversation(conversation, List.of()));

    assertThat(body.path("messages")).hasSize(4);
    assertThat(body.at("/messages/0/role").asText()).isEqualTo("system");
    assertThat(body.at("/messages/0/content").asText()).isEqualTo("be brief");
    assertThat(body.at("/messages/2/role").asText()).isEqualTo("assistant");
    assertThat(body.at("/messages/3/content").asText()).isEqualTo("q2");
  }
}
