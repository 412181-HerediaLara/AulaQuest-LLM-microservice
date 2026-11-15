package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChatGptCodexRequestFactoryTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String BASE = "https://codex.invalid/backend-api/codex";
  private static final String TOKEN = CodexTestSupport.jwt("{\"sub\":\"student\"}");

  private static ProviderInvocation invocation() {
    return new ProviderInvocation("gpt-5.6-luna", "synthetic-prompt",
        new InferenceSettings("test", null, null, null, null, false, 256), Duration.ofSeconds(3));
  }

  private static ProviderCredentialMaterial credential(String baseUrl, String originator, String token) {
    return new ProviderCredentialMaterial(ChatGptCodexProviderAdapter.PROVIDER_KEY,
        configuration(baseUrl, originator),
        Map.of(ChatGptCodexProviderAdapter.ACCESS_TOKEN, token,
            ChatGptCodexProviderAdapter.ACCOUNT_ID, "account-1"));
  }

  private static Map<String, String> configuration(String baseUrl, String originator) {
    if (originator == null) {
      return Map.of(ChatGptCodexProviderAdapter.BASE_URL, baseUrl);
    }
    return Map.of(ChatGptCodexProviderAdapter.BASE_URL, baseUrl,
        ChatGptCodexProviderAdapter.ORIGINATOR, originator);
  }

  private static HttpRequest request(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    try {
      return new ChatGptCodexRequestFactory(JSON).create(credential, invocation, Duration.ofSeconds(3));
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  @Test
  void sendsThePromptAsOneUserItemWithNeutralInstructions() {
    JsonNode body = CodexTestSupport.jsonBody(request(credential(BASE, null, TOKEN), invocation()));

    assertThat(body.path("model").asText()).isEqualTo("gpt-5.6-luna");
    assertThat(body.path("instructions").asText()).isEqualTo("You are a helpful assistant.");
    assertThat(body.path("store").asBoolean()).isFalse();
    assertThat(body.path("stream").asBoolean()).isTrue();
    assertThat(body.path("input")).hasSize(1);
    assertThat(body.at("/input/0/role").asText()).isEqualTo("user");
    assertThat(body.at("/input/0/content/0/type").asText()).isEqualTo("input_text");
    assertThat(body.at("/input/0/content/0/text").asText()).isEqualTo("synthetic-prompt");
    assertThat(body.has("prompt_cache_key")).isFalse();
  }

  @Test
  void mapsTheConversationRolesToResponsesItems() {
    var system = ChatMessage.system("Sos un tutor.");
    var user = ChatMessage.user("Hola");
    var call = new ToolCall("call_1", "read_file", "{\"path\":\"Main.java\"}");
    var assistant = ChatMessage.assistantToolUse("Voy a leer.", List.of(call));
    var tool = ChatMessage.toolResult("call_1", "class Main {}", false);
    var tools = List.of(new ToolDefinition("read_file", "lee un archivo",
        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}}}"));
    var invocation = invocation().withConversation(List.of(system, user, assistant, tool), tools)
        .withPromptCacheKey("turn-1");

    JsonNode body = CodexTestSupport.jsonBody(request(credential(BASE, null, TOKEN), invocation));

    assertThat(body.path("instructions").asText()).isEqualTo("Sos un tutor.");
    assertThat(body.path("input")).hasSize(4);
    assertThat(body.at("/input/0/role").asText()).isEqualTo("user");
    assertThat(body.at("/input/0/content/0/type").asText()).isEqualTo("input_text");
    assertThat(body.at("/input/1/role").asText()).isEqualTo("assistant");
    assertThat(body.at("/input/1/content/0/type").asText()).isEqualTo("output_text");
    assertThat(body.at("/input/1/content/0/text").asText()).isEqualTo("Voy a leer.");
    assertThat(body.at("/input/2/type").asText()).isEqualTo("function_call");
    assertThat(body.at("/input/2/call_id").asText()).isEqualTo("call_1");
    assertThat(body.at("/input/2/name").asText()).isEqualTo("read_file");
    assertThat(body.at("/input/2/arguments").asText()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(body.at("/input/3/type").asText()).isEqualTo("function_call_output");
    assertThat(body.at("/input/3/call_id").asText()).isEqualTo("call_1");
    assertThat(body.at("/input/3/output").asText()).isEqualTo("class Main {}");
    assertThat(body.at("/tools/0/type").asText()).isEqualTo("function");
    assertThat(body.at("/tools/0/name").asText()).isEqualTo("read_file");
    assertThat(body.at("/tools/0/description").asText()).isEqualTo("lee un archivo");
    assertThat(body.at("/tools/0/parameters/properties/path/type").asText()).isEqualTo("string");
    assertThat(body.path("prompt_cache_key").asText()).isEqualTo("turn-1");
  }

  @Test
  void joinsSeveralSystemMessagesAndSkipsAnEmptyOne() {
    var invocation = invocation().withConversation(List.of(
        ChatMessage.system("Uno."), ChatMessage.system("Dos."), ChatMessage.user("Hola")), List.of());

    JsonNode body = CodexTestSupport.jsonBody(request(credential(BASE, null, TOKEN), invocation));

    assertThat(body.path("instructions").asText()).isEqualTo("Uno.\n\nDos.");
  }

  @Test
  void aBlankSystemMessageFallsBackToNeutralInstructions() {
    var invocation = invocation().withConversation(List.of(
        ChatMessage.system("   "), ChatMessage.user("Hola")), List.of());

    JsonNode body = CodexTestSupport.jsonBody(request(credential(BASE, null, TOKEN), invocation));

    assertThat(body.path("instructions").asText())
        .isEqualTo(ChatGptCodexRequestFactory.NEUTRAL_INSTRUCTIONS);
  }

  @Test
  void buildsTheEndpointFromTheConfiguredBaseUrl() {
    assertThat(request(credential(BASE, null, TOKEN), invocation()).uri().toString())
        .isEqualTo(BASE + "/responses");
    assertThat(request(credential(BASE + "/", null, TOKEN), invocation()).uri().toString())
        .isEqualTo(BASE + "/responses");
    assertThat(request(credential(BASE + "/responses", null, TOKEN), invocation()).uri().toString())
        .isEqualTo(BASE + "/responses");
    assertThat(request(new ProviderCredentialMaterial("chatgpt-codex", Map.of(),
        Map.of(ChatGptCodexProviderAdapter.ACCESS_TOKEN, TOKEN,
            ChatGptCodexProviderAdapter.ACCOUNT_ID, "account-1")), invocation()).uri().toString())
        .isEqualTo(ChatGptCodexRequestFactory.DEFAULT_BASE_URL + "/responses");
  }

  @Test
  void sendsTheDefaultOrTheConfiguredOriginator() {
    assertThat(request(credential(BASE, null, TOKEN), invocation()).headers().firstValue("originator"))
        .contains("tpi-llm");
    assertThat(request(credential(BASE, "custom-originator", TOKEN), invocation())
        .headers().firstValue("originator")).contains("custom-originator");
  }

  @Test
  void sendsTheResidencyClaimWhenTheTokenCarriesIt() {
    String token = CodexTestSupport.jwt("{\"https://api.openai.com/auth\":{\"chatgpt_data_residency\":\"eu\"}}");

    HttpRequest request = request(credential(BASE, null, token), invocation());

    assertThat(request.headers().firstValue("x-openai-internal-codex-residency")).contains("eu");
  }

  @Test
  void omitsTheResidencyHeaderWhenTheTokenHasNoClaim() {
    HttpRequest request = request(credential(BASE, null, TOKEN), invocation());

    assertThat(request.headers().firstValue("x-openai-internal-codex-residency")).isEmpty();
  }
}
