package ar.edu.utn.frc.tup.piv.llm.provider.openai;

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

class OpenAiCompatibleToolsTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL = new ProviderCredentialMaterial("openai",
      Map.of("baseUrl", "https://provider.invalid"), Map.of("apiKey", "k"));

  @Test
  void translatesToolsToolCallsAndToolRoleToChatCompletions() {
    var captured = new AtomicReference<HttpRequest>();
    new OpenAiCompatibleProviderAdapter(JSON, request -> {
      captured.set(request);
      return ProviderRequestBodies.fixture("openai/tool-use-response.json");
    }).invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(ProviderRequestBodies.json(captured.get()))
        .isEqualTo(ProviderRequestBodies.fixtureJson("openai/tools-request.json"));
  }

  @Test
  void parsesToolCallsAndTheToolCallsFinishReason() {
    ProviderReply reply = new OpenAiCompatibleProviderAdapter(JSON,
        request -> ProviderRequestBodies.fixture("openai/tool-use-response.json"))
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.text()).isEmpty();
    assertThat(reply.toolCalls()).hasSize(1);
    assertThat(reply.toolCalls().get(0).id()).isEqualTo("call_9");
    assertThat(reply.toolCalls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
  }

  @Test
  void keepsToolSupportOnReasoningModels() {
    var adapter = new OpenAiCompatibleProviderAdapter(JSON);

    assertThat(adapter.descriptor().capabilities().tools()).isTrue();
    assertThat(adapter.capabilitiesFor("o3-mini").tools()).isTrue();
  }

  @Test
  void reportsTheCachedPromptTokens() {
    String body = "{\"choices\":[{\"message\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}],"
        + "\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":7,"
        + "\"prompt_tokens_details\":{\"cached_tokens\":100}}}";

    ProviderReply reply = new OpenAiCompatibleProviderAdapter(JSON, request -> body)
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(120);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
    assertThat(reply.reportedUsage().cacheWriteTokens()).isNull();
  }
}
