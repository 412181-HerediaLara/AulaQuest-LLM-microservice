package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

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

class GeminiToolsTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "k"));

  @Test
  void translatesToolsFunctionCallAndFunctionResponse() {
    var captured = new AtomicReference<HttpRequest>();
    new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return ProviderRequestBodies.fixture("gemini/tool-use-response.json");
    }).invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(ProviderRequestBodies.json(captured.get()))
        .isEqualTo(ProviderRequestBodies.fixtureJson("gemini/tools-request.json"));
  }

  @Test
  void parsesFunctionCallsAsToolUseWithoutTreatingThemAsEmptyAnswers() {
    ProviderReply reply = new GeminiProviderAdapter(JSON,
        request -> ProviderRequestBodies.fixture("gemini/tool-use-response.json"))
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.toolCalls()).hasSize(1);
    assertThat(reply.toolCalls().get(0).id()).startsWith("call_").endsWith("_0");
    assertThat(reply.toolCalls().get(0).name()).isEqualTo("read_file");
    assertThat(reply.toolCalls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
  }

  @Test
  void declaresToolSupport() {
    assertThat(new GeminiProviderAdapter(JSON).descriptor().capabilities().tools()).isTrue();
  }

  @Test
  void reportsTheCachedContentTokens() {
    String body = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]},\"finishReason\":\"STOP\"}],"
        + "\"usageMetadata\":{\"promptTokenCount\":120,\"candidatesTokenCount\":7,"
        + "\"cachedContentTokenCount\":100}}";

    ProviderReply reply = new GeminiProviderAdapter(JSON, request -> body)
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
  }
}
