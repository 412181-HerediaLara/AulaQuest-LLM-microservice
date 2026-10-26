package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** El esquema llega a Gemini también a través de {@link ProviderRegistry},
 * que envuelve cada adapter con el control de direcciones. */
class GeminiRegistryResponseFormatTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String REPLY =
      "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]}}]}";
  private static final String SCHEMA = "{\"type\":\"object\","
      + "\"properties\":{\"criteria\":{\"type\":\"array\"}},"
      + "\"required\":[\"criteria\"],\"additionalProperties\":false}";

  private static ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));
  }

  private static ProviderInvocation invocation() {
    return new ProviderInvocation("gemini-3.5-flash-lite", "prompt",
        new InferenceSettings("test", null, null, null, null, false, 128), Duration.ofSeconds(3));
  }

  private static JsonNode generationConfig(HttpRequest request) {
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
    try {
      return JSON.readTree(out.toString(StandardCharsets.UTF_8)).get("generationConfig");
    } catch (java.io.IOException exception) {
      throw new IllegalStateException(exception);
    }
  }

  @Test
  void theRegisteredAdapterSendsTheSchemaToGemini() {
    var captured = new AtomicReference<HttpRequest>();
    var registry = new ProviderRegistry(List.of(new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return REPLY;
    })));

    registry.required("gemini").invoke(credential(), invocation(), new ResponseFormat("response", SCHEMA));

    var config = generationConfig(captured.get());
    assertThat(config.get("responseMimeType").asText()).isEqualTo("application/json");
    assertThat(config.get("responseJsonSchema").get("required").get(0).asText()).isEqualTo("criteria");
  }

  @Test
  void withoutAFormatTheRegisteredAdapterSendsNoSchema() {
    var captured = new AtomicReference<HttpRequest>();
    var registry = new ProviderRegistry(List.of(new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return REPLY;
    })));

    registry.required("gemini").invoke(credential(), invocation());

    assertThat(generationConfig(captured.get()).has("responseJsonSchema")).isFalse();
  }
}
