package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AnthropicToolsTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("anthropic", Map.of(), Map.of("apiKey", "k"));

  @Test
  void translatesToolsToolUseAndToolResultToTheMessagesApi() {
    var captured = new AtomicReference<HttpRequest>();
    new AnthropicProviderAdapter(JSON, request -> {
      captured.set(request);
      return ProviderRequestBodies.fixture("anthropic/tool-use-response.json");
    }).invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(ProviderRequestBodies.json(captured.get()))
        .isEqualTo(ProviderRequestBodies.fixtureJson("anthropic/tools-request.json"));
  }

  @Test
  void parsesToolUseBlocksWithoutMixingTheirInputIntoTheText() {
    ProviderReply reply = new AnthropicProviderAdapter(JSON,
        request -> ProviderRequestBodies.fixture("anthropic/tool-use-response.json"))
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.text()).isEqualTo("Reading it.");
    assertThat(reply.toolCalls()).hasSize(1);
    assertThat(reply.toolCalls().get(0).id()).isEqualTo("toolu_1");
    assertThat(reply.toolCalls().get(0).name()).isEqualTo("read_file");
    assertThat(reply.toolCalls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\",\"text\":\"decoy\"}");
  }

  @Test
  void declaresToolSupport() {
    assertThat(new AnthropicProviderAdapter(JSON).descriptor().capabilities().tools()).isTrue();
  }

  @Test
  void marksTheFixedPrefixAsCacheableAndReportsCachedTokens() {
    String body = "{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}],\"stop_reason\":\"end_turn\","
        + "\"usage\":{\"input_tokens\":4,\"cache_read_input_tokens\":100,\"cache_creation_input_tokens\":20,"
        + "\"output_tokens\":7}}";

    ProviderReply reply = new AnthropicProviderAdapter(JSON, request -> body)
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(4);
    assertThat(reply.reportedUsage().cacheWriteTokens()).isEqualTo(20);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
    assertThat(reply.reportedUsage().cacheWriteTokens()).isEqualTo(20);
    assertThat(reply.inputTokens()).isEqualTo(4);
  }

  @Test
  void marksTheLastToolWhenThereIsNoSystemText() {
    var captured = new AtomicReference<HttpRequest>();
    var invocation = new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation("m", "q",
        ToolConversationFixture.SETTINGS, java.time.Duration.ofSeconds(1))
        .withConversation(java.util.List.of(ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage.user("q")),
            java.util.List.of(ToolConversationFixture.readFile()));
    new AnthropicProviderAdapter(JSON, request -> {
      captured.set(request);
      return "{\"content\":[{\"text\":\"ok\"}]}";
    }).invoke(CREDENTIAL, invocation);

    var body = ProviderRequestBodies.json(captured.get());
    assertThat(body.has("system")).isFalse();
    assertThat(body.at("/tools/0/cache_control/type").asText()).isEqualTo("ephemeral");
  }
}
