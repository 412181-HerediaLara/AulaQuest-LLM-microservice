package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
