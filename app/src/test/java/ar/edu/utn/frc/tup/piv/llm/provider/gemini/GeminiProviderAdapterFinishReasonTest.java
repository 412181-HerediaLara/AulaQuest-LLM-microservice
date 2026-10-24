package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Gemini como evaluador: motivo de fin, razonamiento facturado y JSON pedido
 * por responseMimeType, contra un transporte simulado. */
class GeminiProviderAdapterFinishReasonTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  private static ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));
  }

  private static ProviderInvocation invocation(boolean structuredJson) {
    return new ProviderInvocation("gemini-3.5-flash-lite", "synthetic-prompt",
        new InferenceSettings("test", null, null, null, null, structuredJson, 64), Duration.ofSeconds(3));
  }

  private static ProviderReply invoke(String body) {
    return new GeminiProviderAdapter(JSON, request -> body).invoke(credential(), invocation(false));
  }

  private static String candidate(String parts, String finishReason, String usage) {
    String finish = finishReason == null ? "" : ",\"finishReason\":\"" + finishReason + "\"";
    return "{\"candidates\":[{\"content\":{\"parts\":[" + parts + "]}" + finish + "}]"
        + (usage == null ? "" : ",\"usageMetadata\":" + usage) + "}";
  }

  private static String text(String value) {
    return "{\"text\":\"" + value + "\"}";
  }

  private static String thought(String value) {
    return "{\"text\":\"" + value + "\",\"thought\":true}";
  }

  @Test
  void maxTokensIsReportedAsLengthAndStopAsStop() {
    assertThat(invoke(candidate(text("{ a"), "MAX_TOKENS", null)).finishReason())
        .isEqualTo(FinishReason.LENGTH);
    assertThat(invoke(candidate(text("ok"), "STOP", null)).finishReason()).isEqualTo(FinishReason.STOP);
    assertThat(invoke(candidate(text("ok"), "stop", null)).finishReason()).isEqualTo(FinishReason.STOP);
  }

  @Test
  void anUnmappedOrMissingFinishReasonIsUnknown() {
    assertThat(invoke(candidate(text("ok"), "OTHER", null)).finishReason()).isEqualTo(FinishReason.UNKNOWN);
    assertThat(invoke(candidate(text("ok"), null, null)).finishReason()).isEqualTo(FinishReason.UNKNOWN);
  }

  @Test
  void thoughtsTokenCountIsReportedAndBilledAsOutput() {
    var reply = invoke(candidate(thought("pensado") + "," + text("ok"), "STOP",
        "{\"promptTokenCount\":11,\"candidatesTokenCount\":5,\"thoughtsTokenCount\":40}"));

    assertThat(reply.text()).isEqualTo("ok");
    assertThat(reply.inputTokens()).isEqualTo(11);
    assertThat(reply.outputTokens()).isEqualTo(45);
    assertThat(reply.reportedUsage().outputTokens()).isEqualTo(45);
    assertThat(reply.reportedUsage().reasoningTokens()).isEqualTo(40);
    assertThat(reply.usageReported()).isTrue();
  }

  @Test
  void withoutThoughtsTheOutputIsTheCandidateCount() {
    var reply = invoke(candidate(text("ok"), "STOP", "{\"promptTokenCount\":11,\"candidatesTokenCount\":5}"));

    assertThat(reply.outputTokens()).isEqualTo(5);
    assertThat(reply.reportedUsage().reasoningTokens()).isNull();
  }

  @Test
  void aBudgetSpentOnThoughtsComesBackAsAnEmptyTruncatedReplyThatIsStillBilled() {
    var reply = invoke(candidate(thought("solo razonamiento"), "MAX_TOKENS",
        "{\"promptTokenCount\":11,\"thoughtsTokenCount\":64}"));

    assertThat(reply.text()).isEmpty();
    assertThat(reply.finishReason()).isEqualTo(FinishReason.LENGTH);
    assertThat(reply.outputTokens()).isEqualTo(64);
    assertThat(reply.reportedUsage().reasoningTokens()).isEqualTo(64);
  }

  @Test
  void anEmptyAnswerThatWasNotCutStillFails() {
    assertThatThrownBy(() -> invoke(candidate(thought("x"), "STOP", null)))
        .isInstanceOfSatisfying(ProviderException.class,
            error -> assertThat(error.code()).isEqualTo("EMPTY_RESPONSE"));
  }

  @Test
  void aSafetyCutWithPartialTextStillFailsAsBlocked() {
    assertThatThrownBy(() -> invoke(candidate(text("parcial"), "SAFETY", null)))
        .isInstanceOfSatisfying(ProviderException.class,
            error -> assertThat(error.code()).isEqualTo("CONTENT_BLOCKED"));
  }

  @Test
  void structuredJsonAsksGeminiForAJsonResponse() {
    assertThat(generationConfig(true).path("responseMimeType").asText()).isEqualTo("application/json");
    assertThat(generationConfig(false).has("responseMimeType")).isFalse();
    assertThat(new GeminiProviderAdapter(JSON).descriptor().capabilities().structuredJson()).isTrue();
  }

  private static JsonNode generationConfig(boolean structuredJson) {
    var captured = new AtomicReference<HttpRequest>();
    new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return candidate(text("{}"), "STOP", null);
    }).invoke(credential(), invocation(structuredJson));
    try {
      return JSON.readTree(body(captured.get())).path("generationConfig");
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String body(HttpRequest request) {
    var bytes = new ByteArrayOutputStream();
    var done = new CompletableFuture<Void>();
    request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
      @Override
      public void onSubscribe(Flow.Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
      }

      @Override
      public void onNext(ByteBuffer item) {
        byte[] chunk = new byte[item.remaining()];
        item.get(chunk);
        bytes.writeBytes(chunk);
      }

      @Override
      public void onError(Throwable throwable) {
        done.completeExceptionally(throwable);
      }

      @Override
      public void onComplete() {
        done.complete(null);
      }
    });
    done.join();
    return bytes.toString(StandardCharsets.UTF_8);
  }
}
