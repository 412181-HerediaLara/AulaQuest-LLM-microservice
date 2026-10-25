package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** El esquema de salida llega a Gemini como {@code responseJsonSchema}. */
class GeminiProviderAdapterResponseFormatTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String REPLY =
      "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]}}]}";
  private static final String SCHEMA = "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
      + "\"type\":\"object\",\"properties\":{\"criteria\":{\"type\":\"array\"}},"
      + "\"required\":[\"criteria\"],\"additionalProperties\":false}";

  private static ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));
  }

  private static ProviderInvocation invocation() {
    return new ProviderInvocation("gemini-3.5-flash-lite", "prompt",
        new InferenceSettings("test", null, null, null, null, true, 128), Duration.ofSeconds(3));
  }

  private static JsonNode generationConfig(HttpRequest request) throws Exception {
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
    return JSON.readTree(out.toString(StandardCharsets.UTF_8)).get("generationConfig");
  }

  @Test
  void aResponseFormatAddsTheJsonSchemaWithoutTheSchemaKeyword() throws Exception {
    var captured = new AtomicReference<HttpRequest>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      captured.set(request);
      return REPLY;
    });

    adapter.invoke(credential(), invocation(), new ResponseFormat("response", SCHEMA));

    var config = generationConfig(captured.get());
    assertThat(config.get("responseMimeType").asText()).isEqualTo("application/json");
    assertThat(config.has("responseSchema")).isFalse();
    var schema = config.get("responseJsonSchema");
    assertThat(schema.has("$schema")).isFalse();
    assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
    assertThat(schema.get("required").get(0).asText()).isEqualTo("criteria");
  }

  @Test
  void withoutAResponseFormatTheBodyIsTheSameAsToday() throws Exception {
    var bodies = new java.util.ArrayList<JsonNode>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      try {
        bodies.add(generationConfig(request));
      } catch (Exception exception) {
        throw new IllegalStateException(exception);
      }
      return REPLY;
    });

    adapter.invoke(credential(), invocation());
    adapter.invoke(credential(), invocation(), null);

    assertThat(bodies.get(1)).isEqualTo(bodies.get(0));
    assertThat(bodies.get(0).has("responseJsonSchema")).isFalse();
  }
}
