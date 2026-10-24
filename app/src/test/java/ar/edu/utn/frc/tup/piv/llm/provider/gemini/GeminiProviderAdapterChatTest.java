package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Contrato HTTP del chat Gemini: URL, credencial, payload, respuesta y
 * bloqueos, sin llamadas comerciales. */
class GeminiProviderAdapterChatTest {
  private static final String MODEL = "gemini-3.5-flash-lite";
  private static final ObjectMapper JSON = new ObjectMapper();

  private static ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));
  }

  private static ProviderInvocation invocation() {
    return new ProviderInvocation(MODEL, "synthetic-prompt",
        new InferenceSettings("test", 0.2, 0.9, 40, 7L, false, 128), Duration.ofSeconds(3));
  }

  private static String reply(String text) {
    return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"" + text + "\"}]}}],"
        + "\"usageMetadata\":{\"promptTokenCount\":11,\"candidatesTokenCount\":5},"
        + "\"modelVersion\":\"reported-v1\"}";
  }

  @Test
  void sendsTheDocumentedRequestAndMapsTheResponse() {
    var captured = new AtomicReference<HttpRequest>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return reply("hola");
    });

    ProviderReply reply = adapter.invoke(credential(), invocation());

    assertThat(reply.text()).isEqualTo("hola");
    assertThat(reply.inputTokens()).isEqualTo(11);
    assertThat(reply.outputTokens()).isEqualTo(5);
    assertThat(reply.providerFingerprint()).isEqualTo("reported-v1");
    assertThat(captured.get().uri().toString())
        .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent");
    assertThat(captured.get().headers().firstValue("x-goog-api-key")).contains("synthetic-key");
    assertThat(captured.get().bodyPublisher()).isNotNull();
  }

  @Test
  void filtersThoughtPartsFromTheVisibleAnswer() {
    String body = "{\"candidates\":[{\"content\":{\"parts\":["
        + "{\"text\":\"razonamiento interno\",\"thought\":true},"
        + "{\"text\":\"respuesta visible\"}]}}]}";
    var adapter = new GeminiProviderAdapter(JSON, request -> body);

    assertThat(adapter.invoke(credential(), invocation()).text())
        .isEqualTo("respuesta visible");
  }

  @Test
  void aBlockedPromptFailsWithAContentBlockedCode() {
    String body = "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}";
    var adapter = new GeminiProviderAdapter(JSON, request -> body);

    assertThatThrownBy(() -> adapter.invoke(credential(), invocation()))
        .isInstanceOfSatisfying(ProviderException.class,
            error -> assertThat(error.code()).isEqualTo("CONTENT_BLOCKED"));
  }

  @Test
  void aCandidateCutBySafetyOrRecitationFailsWithAContentBlockedCode() {
    for (String reason : new String[] {"SAFETY", "RECITATION"}) {
      String empty = "{\"candidates\":[{\"finishReason\":\"" + reason + "\"}]}";
      String partial = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"texto a medias\"}]},"
          + "\"finishReason\":\"" + reason + "\"}]}";
      for (String body : new String[] {empty, partial}) {
        var adapter = new GeminiProviderAdapter(JSON, request -> body);

        assertThatThrownBy(() -> adapter.invoke(credential(), invocation()))
            .isInstanceOfSatisfying(ProviderException.class,
                error -> assertThat(error.code()).isEqualTo("CONTENT_BLOCKED"));
      }
    }
  }

  @Test
  void onlyTheFirstCandidateIsTheAnswer() {
    String body = "{\"candidates\":["
        + "{\"content\":{\"parts\":[{\"text\":\"primera\"}]},\"finishReason\":\"STOP\"},"
        + "{\"content\":{\"parts\":[{\"text\":\"segunda\"}]},\"finishReason\":\"STOP\"}]}";
    var adapter = new GeminiProviderAdapter(JSON, request -> body);

    assertThat(adapter.invoke(credential(), invocation()).text()).isEqualTo("primera");
  }

  @Test
  void anEmptyCandidateListFailsInsteadOfReturningAnEmptyAnswer() {
    var adapter = new GeminiProviderAdapter(JSON, request -> "{\"candidates\":[]}");

    assertThatThrownBy(() -> adapter.invoke(credential(), invocation()))
        .isInstanceOfSatisfying(ProviderException.class,
            error -> assertThat(error.code()).isEqualTo("EMPTY_RESPONSE"));
  }

  @Test
  void aConfiguredAllowlistWidensTheRegistrableModels() {
    var adapter = new GeminiProviderAdapter(JSON, request -> "{}",
        GeminiModelCatalog.normalizeAllowed(java.util.List.of("models/gemini-4-flash")));

    assertThat(adapter.isRegistrable(Map.of(), "gemini-4-flash")).isTrue();
    assertThat(adapter.isRegistrable(Map.of(), MODEL)).isFalse();
  }
}
