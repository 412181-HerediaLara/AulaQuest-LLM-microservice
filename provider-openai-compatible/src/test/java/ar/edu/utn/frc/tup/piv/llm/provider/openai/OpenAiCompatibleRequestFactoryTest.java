package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Flow;
import org.junit.jupiter.api.Test;

/** El tope de salida de la invocación llega al proveedor como {@code max_tokens}. */
class OpenAiCompatibleRequestFactoryTest {
  private final ObjectMapper json = new ObjectMapper();

  @Test
  void sendsTheInvocationOutputTokenCapAsMaxTokens() throws Exception {
    var settings = new InferenceSettings("runtime-v2", null, null, null, null, false, 2048);
    var invocation = new ProviderInvocation("openai/gpt-oss-20b", "prompt", settings,
        Duration.ofSeconds(1));

    var request = new OpenAiCompatibleRequestFactory(json)
        .create("https://provider.invalid/v1", "synthetic-test-key", invocation);

    var body = json.readTree(body(request));
    assertThat(body.get("max_tokens").asInt()).isEqualTo(2048);
    assertThat(body.get("model").asText()).isEqualTo("openai/gpt-oss-20b");
    assertThat(body.has("reasoning_effort")).isFalse();
  }

  @Test
  void aStudentCallAsksOpenAiNotToStoreTheExchangeInBothModes() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);
    var student = invocation().withoutProviderStorage();

    var plain = json.readTree(body(factory.create("https://api.openai.com/v1", "synthetic-test-key", student)));
    var streamed = json.readTree(body(factory.create("https://api.openai.com/v1", "synthetic-test-key", student,
        null, true)));

    assertThat(plain.get("store").isBoolean()).isTrue();
    assertThat(plain.get("store").asBoolean()).isFalse();
    assertThat(streamed.get("store").asBoolean()).isFalse();
  }

  @Test
  void storeFalseIsOnlySentToTheHostWhereItIsDocumented() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);
    var student = invocation().withoutProviderStorage();

    for (String host : new String[] {"https://api.groq.com/openai/v1", "https://openrouter.ai/api/v1",
        "https://api.deepseek.com/v1", "https://api.mistral.ai/v1", "https://api.together.xyz/v1"}) {
      var plain = json.readTree(body(factory.create(host, "synthetic-test-key", student)));
      var streamed = json.readTree(body(factory.create(host, "synthetic-test-key", student, null, true)));

      assertThat(plain.has("store")).as(host).isFalse();
      assertThat(streamed.has("store")).as(host).isFalse();
    }
  }

  @Test
  void anyOtherCallKeepsTheBodyWithoutAStoreField() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);

    var plain = json.readTree(body(factory.create("https://api.openai.com/v1", "synthetic-test-key", invocation())));
    var streamed = json.readTree(body(factory.create("https://api.openai.com/v1", "synthetic-test-key", invocation(),
        null, true)));

    assertThat(plain.has("store")).isFalse();
    assertThat(streamed.has("store")).isFalse();
  }

  @Test
  void openRouterIsAskedForTheFastestRouteAndOtherHostsAreNot() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);

    var openRouter = json.readTree(body(factory.create("https://openrouter.ai/api/v1",
        "synthetic-test-key", invocation())));
    var groq = json.readTree(body(factory.create("https://api.groq.com/openai/v1",
        "synthetic-test-key", invocation())));

    assertThat(openRouter.get("provider").get("sort").asText()).isEqualTo("latency");
    assertThat(groq.has("provider")).isFalse();
  }

  @Test
  void theReasoningEffortReachesGptOssInEachProvidersFormat() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);
    var settings = new InferenceSettings("runtime-v2", null, null, null, null, false, 256, "low");
    var gptOss = new ProviderInvocation("openai/gpt-oss-20b", "prompt", settings, Duration.ofSeconds(1));
    var qwen = new ProviderInvocation("qwen/qwen3.8-27b", "prompt", settings, Duration.ofSeconds(1));

    var groq = json.readTree(body(factory.create("https://api.groq.com/openai/v1",
        "synthetic-test-key", gptOss)));
    var openRouter = json.readTree(body(factory.create("https://openrouter.ai/api/v1",
        "synthetic-test-key", gptOss)));
    var otherModel = json.readTree(body(factory.create("https://api.groq.com/openai/v1",
        "synthetic-test-key", qwen)));

    assertThat(groq.get("reasoning_effort").asText()).isEqualTo("low");
    assertThat(groq.has("reasoning")).isFalse();
    assertThat(openRouter.get("reasoning").get("effort").asText()).isEqualTo("low");
    assertThat(openRouter.has("reasoning_effort")).isFalse();
    assertThat(otherModel.has("reasoning_effort")).isFalse();
    assertThat(otherModel.has("reasoning")).isFalse();
  }

  @Test
  void deepseekAndTheOpenCodeGatewayGetTheReasoningEffortAndGroqQwenNothing() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);
    var settings = new InferenceSettings("runtime-v2", null, null, null, null, false, 256, "none");
    var deepseek = new ProviderInvocation("deepseek-v4.1-flash", "prompt", settings, Duration.ofSeconds(1));
    var qwen = new ProviderInvocation("qwen/qwen3.8-27b", "prompt", settings, Duration.ofSeconds(1));

    var opencode = json.readTree(body(factory.create("https://opencode.ai/zen/go/v1",
        "synthetic-test-key", deepseek)));
    var groqQwen = json.readTree(body(factory.create("https://api.groq.com/openai/v1",
        "synthetic-test-key", qwen)));
    var openCodeQwen = json.readTree(body(factory.create("https://opencode.ai/zen/go/v1",
        "synthetic-test-key", qwen)));

    assertThat(opencode.get("reasoning_effort").asText()).isEqualTo("none");
    assertThat(groqQwen.has("reasoning_effort")).isFalse();
    // El gateway de OpenCode acepta el parámetro para todos sus modelos (el árbitro es qwen).
    assertThat(openCodeQwen.get("reasoning_effort").asText()).isEqualTo("none");
    assertThat(openCodeQwen.has("reasoning")).isFalse();
  }

  @Test
  void withoutAResponseFormatTheBodyHasNoResponseFormat() throws Exception {
    var withNull = new OpenAiCompatibleRequestFactory(json)
        .create("https://provider.invalid/v1", "synthetic-test-key", invocation(), null);
    var legacy = new OpenAiCompatibleRequestFactory(json)
        .create("https://provider.invalid/v1", "synthetic-test-key", invocation());

    assertThat(body(withNull)).isEqualTo(body(legacy));
    assertThat(json.readTree(body(withNull)).has("response_format")).isFalse();
  }

  @Test
  void aResponseFormatIsSentAsANonStrictJsonSchema() throws Exception {
    var schema = "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}},"
        + "\"additionalProperties\":false}";

    var request = new OpenAiCompatibleRequestFactory(json).create("https://provider.invalid/v1",
        "synthetic-test-key", invocation(), new ResponseFormat("response", schema));

    var format = json.readTree(body(request)).get("response_format");
    assertThat(format.get("type").asText()).isEqualTo("json_schema");
    assertThat(format.get("json_schema").get("name").asText()).isEqualTo("response");
    assertThat(format.get("json_schema").get("strict").asBoolean()).isFalse();
    assertThat(format.get("json_schema").get("schema")).isEqualTo(json.readTree(schema));
  }

  @Test
  void onlyOpenAiItselfGetsThePromptCacheKey() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);
    var keyed = invocation().withPromptCacheKey("tpi-assistant-abc");

    var openAi = json.readTree(body(factory.create("https://api.openai.com/v1", "synthetic-test-key", keyed)));
    var groq = json.readTree(body(factory.create("https://api.groq.com/openai/v1", "synthetic-test-key", keyed)));
    var unkeyed = json.readTree(body(factory.create("https://api.openai.com/v1", "synthetic-test-key",
        invocation())));

    assertThat(openAi.get("prompt_cache_key").asText()).isEqualTo("tpi-assistant-abc");
    assertThat(groq.has("prompt_cache_key")).isFalse();
    assertThat(unkeyed.has("prompt_cache_key")).isFalse();
  }

  @Test
  void twoStepsOfATurnShareTheSerializedSystemFirstTurnAndTools() throws Exception {
    var factory = new OpenAiCompatibleRequestFactory(json);
    var tools = List.of(new ToolDefinition("list_dir", "list", "{\"type\":\"object\"}"),
        new ToolDefinition("read_file", "read", "{\"type\":\"object\",\"properties\":{\"path\":{}}}"));
    var system = ChatMessage.system("Sos el asistente. Modo del intento: PRACTICE.");
    var question = ChatMessage.user("<mensaje_alumno>\n¿Qué hace Main?\n</mensaje_alumno>");
    var call = new ToolCall("call_1", "read_file", "{\"path\":\"Main.java\"}");
    var first = invocation().withConversation(List.of(system, question), tools).withPromptCacheKey("k");
    var second = invocation().withConversation(List.of(system, question,
        new ChatMessage(ChatMessage.Role.ASSISTANT, List.of(new ContentBlock.ToolUse(call))),
        new ChatMessage(ChatMessage.Role.TOOL, List.of(new ContentBlock.ToolResult("call_1", "class Main {}",
            false)))), tools).withPromptCacheKey("k");

    String one = body(factory.create("https://api.openai.com/v1", "synthetic-test-key", first));
    String two = body(factory.create("https://api.openai.com/v1", "synthetic-test-key", second));

    String firstTurns = json.writeValueAsString(json.readTree(one).get("messages"));
    String prefix = firstTurns.substring(0, firstTurns.length() - 1);
    assertThat(two).contains(prefix);
    assertThat(two.indexOf(prefix)).isEqualTo(one.indexOf(prefix));
    assertThat(json.writeValueAsString(json.readTree(two).get("tools")))
        .isEqualTo(json.writeValueAsString(json.readTree(one).get("tools")));
    assertThat(json.readTree(two).get("prompt_cache_key")).isEqualTo(json.readTree(one).get("prompt_cache_key"));
  }

  private static ProviderInvocation invocation() {
    var settings = new InferenceSettings("runtime-v2", null, null, null, null, true, 256);
    return new ProviderInvocation("some-model", "prompt", settings, Duration.ofSeconds(1));
  }

  private static String body(HttpRequest request) {
    var out = new ByteArrayOutputStream();
    request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
      @Override
      public void onSubscribe(Flow.Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
      }

      @Override
      public void onNext(ByteBuffer item) {
        var bytes = new byte[item.remaining()];
        item.get(bytes);
        out.writeBytes(bytes);
      }

      @Override
      public void onError(Throwable throwable) {
        throw new IllegalStateException(throwable);
      }

      @Override
      public void onComplete() {
        // el cuerpo ya quedó acumulado en out
      }
    });
    return out.toString(StandardCharsets.UTF_8);
  }
}
