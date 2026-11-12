package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Gemini recibe {@code "store": false} solo cuando la llamada es con la key de un alumno. */
class GeminiNoStorageTest {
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
  void aStudentCallAsksForNoStorage() {
    var invocation = new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1)).withoutProviderStorage();

    JsonNode body = send(invocation);

    assertThat(body.get("store").isBoolean()).isTrue();
    assertThat(body.get("store").asBoolean()).isFalse();
  }

  @Test
  void anyOtherCallKeepsTheBodyExactlyAsBefore() {
    JsonNode body = send(new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1)));

    assertThat(body.has("store")).isFalse();
    assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("contents", "generationConfig");
  }
}
