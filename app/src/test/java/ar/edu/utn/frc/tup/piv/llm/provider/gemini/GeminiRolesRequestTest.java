package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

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

class GeminiRolesRequestTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String REPLY = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]},"
      + "\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":3,\"candidatesTokenCount\":1}}";
  private static final InferenceSettings SETTINGS = new InferenceSettings("test", null, null, null, null, false, 64);

  private static JsonNode send(ProviderInvocation invocation) {
    var captured = new AtomicReference<HttpRequest>();
    new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return REPLY;
    }).invoke(new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "k")), invocation);
    return ProviderRequestBodies.json(captured.get());
  }

  @Test
  void promptPathStillSendsOneUserContentWithoutRoleOrSystem() {
    JsonNode body = send(new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1)));

    assertThat(body.path("contents")).hasSize(1);
    assertThat(body.at("/contents/0/parts/0/text").asText()).isEqualTo("hello");
    assertThat(body.at("/contents/0").has("role")).isFalse();
    assertThat(body.has("systemInstruction")).isFalse();
  }

  @Test
  void conversationUsesSystemInstructionAndUserAndModelRoles() {
    var conversation = List.of(ChatMessage.system("be brief"), ChatMessage.user("q1"),
        ChatMessage.assistant("a1"), ChatMessage.user("q2"));
    JsonNode body = send(new ProviderInvocation("m", "q2", SETTINGS, Duration.ofSeconds(1), null, true, null)
        .withConversation(conversation, List.of()));

    assertThat(body.at("/systemInstruction/parts/0/text").asText()).isEqualTo("be brief");
    assertThat(body.path("contents")).hasSize(3);
    assertThat(body.at("/contents/0/role").asText()).isEqualTo("user");
    assertThat(body.at("/contents/1/role").asText()).isEqualTo("model");
    assertThat(body.at("/contents/1/parts/0/text").asText()).isEqualTo("a1");
  }
}
