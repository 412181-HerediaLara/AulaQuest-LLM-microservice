package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.DecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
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
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OpenAiDecisionClientTest {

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

  @ParameterizedTest
  @ValueSource(strings = {
      "https://openrouter.ai/api/v1",
      "https://openrouter.ai/api",
      "https://openrouter.ai/api/v1/",
      "http://127.0.0.1:8080/api/v1"
  })
  void decisionUrlStripsV1AndAppendsAlphaDecisions(String baseUrl) {
    String url = OpenAiDecisionClient.decisionUrl(baseUrl);
    assertThat(url).endsWith("/alpha/decisions");
    assertThat(url).doesNotContain("/v1/alpha/decisions");
  }

  @Test
  void createRequestBuildsValidPostWithHeadersAndPayload() throws Exception {
    var captured = new AtomicReference<HttpRequest>();
    var client = new OpenAiDecisionClient(JSON, request -> {
      captured.set(request);
      return REAL_OPENROUTER_RESPONSE;
    });

    var invocation = sampleInvocation();
    var request = client.createRequest("https://openrouter.ai/api/v1", "secret-test-key", invocation);

    assertThat(request.method()).isEqualTo("POST");
    assertThat(request.uri().toString()).isEqualTo("https://openrouter.ai/api/alpha/decisions");
    assertThat(request.timeout()).contains(Duration.ofSeconds(2));
    assertThat(request.headers().firstValue("Authorization")).contains("Bearer secret-test-key");
    assertThat(request.headers().firstValue("Content-Type")).contains("application/json");

    // Validar el cuerpo serializado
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

  @Test
  void parseResponseWithRealOpenRouterPayload() {
    var client = new OpenAiDecisionClient(JSON, request -> REAL_OPENROUTER_RESPONSE);
    var decision = sampleDecision();

    ProviderReply reply = client.parseResponse(REAL_OPENROUTER_RESPONSE, decision);

    assertThat(reply.text()).isEqualTo("{\"intent\":\"asks_solution\",\"confidence\":1}");
    assertThat(reply.inputTokens()).isEqualTo(410);
    assertThat(reply.outputTokens()).isEqualTo(62);
    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(410);
    assertThat(reply.reportedUsage().outputTokens()).isEqualTo(62);
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.STOP);
    assertThat(reply.usageReported()).isTrue();
    assertThat(reply.providerFingerprint()).isNull();
  }

  @Test
  void parseResponseWithFractionalConfidenceAndNoUsage() {
    var client = new OpenAiDecisionClient(JSON, request -> "");
    var decision = sampleDecision();
    String body = """
        {
          "answers": {
            "intent": {
              "type": "choice",
              "choice": "off_topic",
              "confidence": 0.85
            }
          }
        }
        """;

    ProviderReply reply = client.parseResponse(body, decision);

    assertThat(reply.text()).isEqualTo("{\"intent\":\"off_topic\",\"confidence\":0.85}");
    assertThat(reply.inputTokens()).isZero();
    assertThat(reply.outputTokens()).isZero();
    assertThat(reply.reportedUsage().inputTokens()).isNull();
    assertThat(reply.reportedUsage().outputTokens()).isNull();
    assertThat(reply.usageReported()).isFalse();
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.STOP);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   ", "{malformed-json"})
  void parseResponseThrowsOnMissingOrEmptyOrMalformedBody(String body) {
    var client = new OpenAiDecisionClient(JSON, request -> "");
    var decision = sampleDecision();

    assertThatThrownBy(() -> client.parseResponse(body, decision))
        .isInstanceOf(ProviderException.class)
        .satisfies(ex -> assertThat(((ProviderException) ex).code()).isEqualTo("INVALID_RESPONSE"));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"model\":\"typesafe/jev-1.13\"}",
      "{\"answers\":{}}",
      "{\"answers\":{\"other_key\":{\"choice\":\"asks_solution\",\"confidence\":1}}}",
      "{\"answers\":{\"intent\":\"not_an_object\"}}"
  })
  void parseResponseThrowsOnMissingAnswersOrQuestionKey(String body) {
    var client = new OpenAiDecisionClient(JSON, request -> "");
    var decision = sampleDecision();

    assertThatThrownBy(() -> client.parseResponse(body, decision))
        .isInstanceOf(ProviderException.class)
        .satisfies(ex -> assertThat(((ProviderException) ex).code()).isEqualTo("INVALID_RESPONSE"));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"answers\":{\"intent\":{\"choice\":null,\"confidence\":1}}}",
      "{\"answers\":{\"intent\":{\"choice\":\"\",\"confidence\":1}}}",
      "{\"answers\":{\"intent\":{\"choice\":\"   \",\"confidence\":1}}}",
      "{\"answers\":{\"intent\":{\"choice\":\"not_in_criteria\",\"confidence\":1}}}"
  })
  void parseResponseThrowsOnInvalidChoice(String body) {
    var client = new OpenAiDecisionClient(JSON, request -> "");
    var decision = sampleDecision();

    assertThatThrownBy(() -> client.parseResponse(body, decision))
        .isInstanceOf(ProviderException.class)
        .satisfies(ex -> assertThat(((ProviderException) ex).code()).isEqualTo("INVALID_RESPONSE"));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"answers\":{\"intent\":{\"choice\":\"asks_solution\"}}}",
      "{\"answers\":{\"intent\":{\"choice\":\"asks_solution\",\"confidence\":\"high\"}}}",
      "{\"answers\":{\"intent\":{\"choice\":\"asks_solution\",\"confidence\":-0.1}}}",
      "{\"answers\":{\"intent\":{\"choice\":\"asks_solution\",\"confidence\":1.01}}}"
  })
  void parseResponseThrowsOnInvalidConfidence(String body) {
    var client = new OpenAiDecisionClient(JSON, request -> "");
    var decision = sampleDecision();

    assertThatThrownBy(() -> client.parseResponse(body, decision))
        .isInstanceOf(ProviderException.class)
        .satisfies(ex -> assertThat(((ProviderException) ex).code()).isEqualTo("INVALID_RESPONSE"));
  }

  @Test
  void invokeExecutesTransportAndReturnsReply() throws Exception {
    var client = new OpenAiDecisionClient(JSON, request -> REAL_OPENROUTER_RESPONSE);
    var reply = client.invoke("https://openrouter.ai/api/v1", "test-key", sampleInvocation());

    assertThat(reply.text()).isEqualTo("{\"intent\":\"asks_solution\",\"confidence\":1}");
    assertThat(reply.inputTokens()).isEqualTo(410);
    assertThat(reply.outputTokens()).isEqualTo(62);
  }

  private static DecisionRequest sampleDecision() {
    Map<String, String> criteria = new LinkedHashMap<>();
    criteria.put("asks_solution", "Pide solucion");
    criteria.put("off_topic", "Otro tema");
    return new DecisionRequest("haceme el TP", "intent", "Clasifica la intencion", criteria);
  }

  private static ProviderInvocation sampleInvocation() {
    return new ProviderInvocation(
        "typesafe/jev-1.13",
        "haceme el TP",
        new InferenceSettings("test", null, null, null, null, false, 32),
        Duration.ofSeconds(2),
        null,
        false,
        sampleDecision());
  }
}
