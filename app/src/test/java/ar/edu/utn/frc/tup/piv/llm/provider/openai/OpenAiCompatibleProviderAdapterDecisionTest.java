package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.DecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenAiCompatibleProviderAdapterDecisionTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final String REAL_OPENROUTER_RESPONSE = """
      {
        "model": "typesafe/jev-1.13-20260917",
        "provider": "TypeSafe",
        "id": "gen-dec-abcdef12345",
        "answers": {
          "intent": {
            "type": "choice",
            "choice": "asks_solution",
            "confidence": 1,
            "probabilities": {
              "asks_solution": 0.0
            }
          }
        },
        "usage": {
          "input_tokens": 410,
          "output_tokens": 62,
          "cost": 0.00001722
        }
      }
      """;

  @Test
  void invokesDecisionEndpointWhenDecisionIsPresent() throws Exception {
    var captured = new AtomicReference<HttpRequest>();
    var adapter = new OpenAiCompatibleProviderAdapter(JSON, request -> {
      captured.set(request);
      return REAL_OPENROUTER_RESPONSE;
    });

    var credential = new ProviderCredentialMaterial(
        "openai-compatible",
        Map.of("baseUrl", "https://openrouter.ai/api/v1"),
        Map.of("apiKey", "sk-or-v1-synthetic-test-key"));

    var reply = adapter.invoke(credential, sampleDecisionInvocation());

    assertThat(reply.text()).isEqualTo("{\"intent\":\"asks_solution\",\"confidence\":1}");
    assertThat(reply.inputTokens()).isEqualTo(410);
    assertThat(reply.outputTokens()).isEqualTo(62);
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.STOP);
    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(410);
    assertThat(reply.reportedUsage().outputTokens()).isEqualTo(62);

    HttpRequest request = captured.get();
    assertThat(request).isNotNull();
    assertThat(request.uri().toString()).isEqualTo("https://openrouter.ai/api/alpha/decisions");
    assertThat(request.headers().firstValue("Authorization")).contains("Bearer sk-or-v1-synthetic-test-key");
    assertThat(request.headers().firstValue("Content-Type")).contains("application/json");

    var subscriber = new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
      private final java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();

      @Override
      public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
      }

      @Override
      public void onNext(java.nio.ByteBuffer item) {
        byte[] bytes = new byte[item.remaining()];
        item.get(bytes);
        buffer.writeBytes(bytes);
      }

      @Override
      public void onError(Throwable throwable) { }

      @Override
      public void onComplete() { }

      String body() {
        return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
      }
    };
    request.bodyPublisher().orElseThrow().subscribe(subscriber);
    JsonNode payload = JSON.readTree(subscriber.body());

    assertThat(payload.path("model").asText()).isEqualTo("typesafe/jev-1.13");
    assertThat(payload.path("state").asText()).isEqualTo("haceme el TP");
    JsonNode question = payload.path("questions").path("intent");
    assertThat(question.path("type").asText()).isEqualTo("choice");
    assertThat(question.path("instructions").asText()).isEqualTo("Clasifica la intencion");
    assertThat(question.path("criteria").path("asks_solution").asText()).isEqualTo("Pide solucion");
    assertThat(question.path("criteria").path("off_topic").asText()).isEqualTo("Otro tema");
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 402, 403, 404, 413, 429, 500, 502, 503, 524, 529})
  void normalizesTransportHttpFailures(int status) {
    String errorBody = status == 402
        ? "{\"error\":{\"code\":\"insufficient_quota\",\"message\":\"Credit balance is zero\"}}"
        : "{\"error\":{\"code\":\"server_error\",\"message\":\"fail\"}}";

    var adapter = new OpenAiCompatibleProviderAdapter(JSON, request -> {
      throw new ProviderException(
          "PROVIDER_HTTP_" + status,
          "El proveedor respondió HTTP " + status,
          null,
          OpenAiEconomicFailure.from(status, errorBody, JSON));
    });

    var credential = new ProviderCredentialMaterial(
        "openai-compatible",
        Map.of("baseUrl", "https://openrouter.ai/api/v1"),
        Map.of("apiKey", "test-key"));

    assertThatThrownBy(() -> adapter.invoke(credential, sampleDecisionInvocation()))
        .isInstanceOf(ProviderException.class)
        .satisfies(ex -> {
          ProviderException pe = (ProviderException) ex;
          assertThat(pe.metadata().httpStatus()).isEqualTo(status);
          if (status == 402) {
            assertThat(pe.metadata().economicExhausted()).isTrue();
          }
          if (status == 429) {
            assertThat(pe.category()).isEqualTo(ProviderFailureCategory.CAPACITY_LIMITED);
          }
          if (status == 401 || status == 403) {
            assertThat(pe.category()).isEqualTo(ProviderFailureCategory.ACCESS_DENIED);
          }
          if (status == 404) {
            assertThat(pe.category()).isEqualTo(ProviderFailureCategory.RESOURCE_NOT_FOUND);
          }
          if (status >= 500) {
            assertThat(pe.category()).isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
          }
        });
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{}",
      "{\"answers\":{\"intent\":{\"type\":\"choice\",\"choice\":\"not_in_criteria\",\"confidence\":1}}}",
      "{\"answers\":{\"intent\":{\"type\":\"choice\",\"choice\":\"asks_solution\",\"confidence\":\"not_a_number\"}}}"
  })
  void propagatesProviderExceptionOnInvalidResponse(String body) {
    var adapter = new OpenAiCompatibleProviderAdapter(JSON, request -> body);
    var credential = new ProviderCredentialMaterial(
        "openai-compatible",
        Map.of("baseUrl", "https://openrouter.ai/api/v1"),
        Map.of("apiKey", "test-key"));

    assertThatThrownBy(() -> adapter.invoke(credential, sampleDecisionInvocation()))
        .isInstanceOf(ProviderException.class);
  }

  @Test
  void withoutDecisionCallsChatCompletionsAsBefore() {
    var captured = new AtomicReference<HttpRequest>();
    var adapter = new OpenAiCompatibleProviderAdapter(JSON, request -> {
      captured.set(request);
      return "{\"choices\":[{\"message\":{\"content\":\"chat-reply\"}}],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":10}}";
    });

    var credential = new ProviderCredentialMaterial(
        "openai-compatible",
        Map.of("baseUrl", "https://provider.invalid"),
        Map.of("apiKey", "chat-key"));

    var chatInvocation = new ProviderInvocation(
        "openai/gpt-oss-20b",
        "chat-prompt",
        new InferenceSettings("test", null, null, null, null, false, 32),
        Duration.ofSeconds(1));

    var reply = adapter.invoke(credential, chatInvocation);

    assertThat(reply.text()).isEqualTo("chat-reply");
    assertThat(reply.inputTokens()).isEqualTo(5);
    assertThat(reply.outputTokens()).isEqualTo(10);
    assertThat(captured.get().uri().toString()).isEqualTo("https://provider.invalid/v1/chat/completions");
  }

  private static ProviderInvocation sampleDecisionInvocation() {
    Map<String, String> criteria = new LinkedHashMap<>();
    criteria.put("asks_solution", "Pide solucion");
    criteria.put("off_topic", "Otro tema");
    var decision = new DecisionRequest("haceme el TP", "intent", "Clasifica la intencion", criteria);

    return new ProviderInvocation(
        "typesafe/jev-1.13",
        "haceme el TP",
        new InferenceSettings("test", null, null, null, null, false, 32),
        Duration.ofSeconds(2),
        null,
        false,
        decision);
  }
}
